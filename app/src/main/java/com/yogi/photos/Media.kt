package com.yogi.photos

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import org.json.JSONArray
import java.util.concurrent.Executors

/** One photo or video. [date] is when it was taken (ms). */
class Item(
    val id: Long,
    val video: Boolean,
    val date: Long,
    val name: String,
    val bucket: String,
    val bucketId: String,
    val mime: String,
    val size: Long,
    val w: Int,
    val h: Int,
    val duration: Long,
    val orientation: Int,
    val path: String
) {
    val uri: Uri get() = ContentUris.withAppendedId(
        if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
}

/** Reads every photo and video from Android's media index. */
object Media {
    @Volatile var all: List<Item> = emptyList()
        private set
    /** what the viewer shows (set before opening it) */
    @Volatile var viewing: List<Item> = emptyList()

    fun canRead(ctx: Context): Boolean = if (Build.VERSION.SDK_INT >= 33)
        ctx.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
            (Build.VERSION.SDK_INT >= 34 && ctx.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED)
    else Build.VERSION.SDK_INT < 23 || ctx.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    fun ask(a: Activity) {
        if (Build.VERSION.SDK_INT >= 34) a.requestPermissions(arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED), 1)
        else if (Build.VERSION.SDK_INT >= 33) a.requestPermissions(arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO), 1)
        else if (Build.VERSION.SDK_INT >= 23) a.requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
    }

    private val PROJ = arrayOf("_id", "media_type", "datetaken", "date_added", "date_modified", "_display_name", "bucket_display_name",
        "bucket_id", "mime_type", "_size", "width", "height", "duration", "orientation", "_data")

    /** Loads everything (background thread). [trashed] = only the recently deleted (Android 11+). */
    fun load(ctx: Context, trashed: Boolean = false): List<Item> {
        val out = ArrayList<Item>()
        val uri = MediaStore.Files.getContentUri("external")
        val sel = "media_type IN (1,3)"
        try {
            val c = if (Build.VERSION.SDK_INT >= 30) {
                val b = Bundle()
                b.putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, sel)
                b.putString(android.content.ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "date_modified DESC")
                b.putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, if (trashed) MediaStore.MATCH_ONLY else MediaStore.MATCH_EXCLUDE)
                ctx.contentResolver.query(uri, PROJ, b, null)
            } else if (trashed) null
            else ctx.contentResolver.query(uri, PROJ, sel, null, "date_modified DESC")
            c?.use {
                while (it.moveToNext()) {
                    val taken = it.getLong(2)
                    val added = it.getLong(3) * 1000
                    val mod = it.getLong(4) * 1000
                    out.add(Item(
                        it.getLong(0), it.getInt(1) == 3,
                        if (taken > 0) taken else if (mod > 0) mod else added,
                        it.getString(5) ?: "", it.getString(6) ?: "Other", it.getString(7) ?: "",
                        it.getString(8) ?: "", it.getLong(9), it.getInt(10), it.getInt(11), it.getLong(12), it.getInt(13),
                        it.getString(14) ?: ""))
                }
            }
        } catch (_: Exception) {
        }
        out.sortByDescending { it.date }
        if (!trashed) all = out
        return out
    }

    // ------------------------------------------------------------------ favourites (kept by Yogi Photos, instant)

    private var favs: MutableSet<Long>? = null

    private fun favSet(): MutableSet<Long> = favs ?: Store.str("favs", "[]").let { s ->
        val a = try { JSONArray(s) } catch (_: Exception) { JSONArray() }
        HashSet<Long>().also { set -> for (i in 0 until a.length()) set.add(a.optLong(i)) }
    }.also { favs = it }

    fun isFav(i: Item): Boolean = favSet().contains(i.id)

    fun setFav(items: List<Item>, on: Boolean) {
        val s = favSet()
        for (i in items) if (on) s.add(i.id) else s.remove(i.id)
        Store.setStr("favs", JSONArray(s.toList()).toString())
    }

    // ------------------------------------------------------------------ delete / restore

    /**
     * Android 11+: moves to the system's Recently deleted (30 days), after Android asks you once for the batch.
     * Older Android: deletes. Returns a request to show, or null when it's already done.
     */
    fun trashRequest(ctx: Context, items: List<Item>, trash: Boolean = true): PendingIntent? {
        val uris = items.map { it.uri }
        if (Build.VERSION.SDK_INT >= 30) return MediaStore.createTrashRequest(ctx.contentResolver, uris, trash)
        for (u in uris) try {
            ctx.contentResolver.delete(u, null, null)
        } catch (e: SecurityException) {
            if (Build.VERSION.SDK_INT >= 29 && e is RecoverableSecurityException) return e.userAction.actionIntent
        } catch (_: Exception) {
        }
        return null
    }

    fun deleteForeverRequest(ctx: Context, items: List<Item>): PendingIntent? =
        if (Build.VERSION.SDK_INT >= 30) MediaStore.createDeleteRequest(ctx.contentResolver, items.map { it.uri }) else trashRequest(ctx, items)

    // ------------------------------------------------------------------ pictures

    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 1024 / 6).toInt()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }
    private val pool = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())

    /** Square-ish thumbnail into [iv]; cancels itself when the view is reused. */
    fun thumb(ctx: Context, item: Item, iv: ImageView, px: Int) {
        val key = "${item.id}|$px"
        iv.tag = key
        cache.get(key)?.let { iv.setImageBitmap(it); return }
        iv.setImageDrawable(null)
        pool.execute {
            if (iv.tag != key) return@execute
            val b = try { makeThumb(ctx, item, px) } catch (_: Throwable) { null }
            if (b != null) cache.put(key, b)
            main.post { if (iv.tag == key && b != null) iv.setImageBitmap(b) }
        }
    }

    private fun makeThumb(ctx: Context, item: Item, px: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= 29) return ctx.contentResolver.loadThumbnail(item.uri, Size(px, px), null)
        @Suppress("DEPRECATION")
        val b = if (item.video) MediaStore.Video.Thumbnails.getThumbnail(ctx.contentResolver, item.id, MediaStore.Video.Thumbnails.MINI_KIND, null)
        else MediaStore.Images.Thumbnails.getThumbnail(ctx.contentResolver, item.id, MediaStore.Images.Thumbnails.MINI_KIND, null)
        return if (b != null && item.orientation != 0) rotate(b, item.orientation) else b
    }

    private fun rotate(b: Bitmap, deg: Int): Bitmap {
        val m = Matrix()
        m.postRotate(deg.toFloat())
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }

    /** Full picture for the viewer, no bigger than [max] pixels on its long side (keeps memory low). */
    fun full(ctx: Context, item: Item, max: Int): Bitmap? = try {
        if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, item.uri)) { d, info, _ ->
                val w = info.size.width
                val h = info.size.height
                val s = maxOf(w, h).toFloat() / max
                if (s > 1f) d.setTargetSize((w / s).toInt().coerceAtLeast(1), (h / s).toInt().coerceAtLeast(1))
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else {
            val o = BitmapFactory.Options()
            o.inJustDecodeBounds = true
            ctx.contentResolver.openInputStream(item.uri)?.use { BitmapFactory.decodeStream(it, null, o) }
            var sample = 1
            while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= max) sample *= 2
            val b = ctx.contentResolver.openInputStream(item.uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            if (b != null && item.orientation != 0) rotate(b, item.orientation) else b
        }
    } catch (_: Throwable) { null }
}
