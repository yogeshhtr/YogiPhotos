package com.yogi.photos

import android.content.Intent
import android.graphics.Color
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.TextView
import android.widget.VideoView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Full-screen photos and videos: swipe sideways, pinch to zoom, swipe down to close. */
class ViewerActivity : AppCompatActivity() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var items: MutableList<Item>
    private lateinit var pager: RecyclerView
    private lateinit var top: LinearLayout
    private lateinit var bottom: LinearLayout
    private lateinit var title: TextView
    private lateinit var sub: TextView
    private lateinit var favBtn: TextView
    private var pos = 0
    private var chrome = true
    private val lm by lazy { LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        items = Media.viewing.toMutableList()
        if (items.isEmpty()) { finish(); return }
        pos = intent.getIntExtra("pos", 0).coerceIn(0, items.size - 1)
        window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        window.statusBarColor = Color.BLACK
        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        pager = RecyclerView(this)
        pager.layoutManager = lm
        pager.adapter = PageAdapter()
        pager.setHasFixedSize(true)
        PagerSnapHelper().attachToRecyclerView(pager)
        pager.scrollToPosition(pos)
        pager.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrollStateChanged(rv: RecyclerView, state: Int) {
                if (state == RecyclerView.SCROLL_STATE_IDLE) {
                    val p = lm.findFirstCompletelyVisibleItemPosition()
                    if (p >= 0 && p != pos) { pos = p; drawInfo() }
                }
            }
        })
        root.addView(pager, FrameLayout.LayoutParams(MATCH, MATCH))

        top = hbox()
        top.setBackgroundColor(0x88000000.toInt())
        top.setPadding(dp(8), dp(30), dp(16), dp(10))
        top.addView(label("‹", 30f, Color.WHITE, true).apply { setPadding(dp(12), 0, dp(14), 0); setOnClickListener { finish() } })
        val tt = vbox()
        title = label("", 16f, Color.WHITE, true)
        sub = label("", 12f, 0xCCFFFFFF.toInt())
        tt.addView(title)
        tt.addView(sub)
        top.addView(tt.lin(0, WRAP, 1f))
        root.addView(top, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP))

        bottom = hbox()
        bottom.setBackgroundColor(0x88000000.toInt())
        bottom.setPadding(dp(8), dp(10), dp(8), dp(26))
        fun action(icon: String, name: String, f: () -> Unit): TextView {
            val v = label("$icon\n$name", 12f, Color.WHITE)
            v.gravity = Gravity.CENTER
            v.setOnClickListener { f() }
            bottom.addView(v, LinearLayout.LayoutParams(0, WRAP, 1f))
            return v
        }
        action("📤", "Share") { share() }
        favBtn = action("♡", "Favourite") { toggleFav() }
        action("✎", "Edit") { edit() }
        action("🗑", "Delete") { delete() }
        action("⋯", "More") { more() }
        root.addView(bottom, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        setContentView(root)
        drawInfo()
    }

    private fun cur(): Item? = items.getOrNull(pos)

    private fun drawInfo() {
        val i = cur() ?: return
        title.text = SimpleDateFormat("d MMMM yyyy", Locale.getDefault()).format(Date(i.date))
        sub.text = SimpleDateFormat("EEEE, HH:mm", Locale.getDefault()).format(Date(i.date)) + "  ·  " + i.bucket
        val f = Media.isFav(i)
        favBtn.text = (if (f) "♥" else "♡") + "\nFavourite"
        favBtn.setTextColor(if (f) C.RED else Color.WHITE)
    }

    private fun toggleChrome() {
        chrome = !chrome
        val v = if (chrome) View.VISIBLE else View.GONE
        top.visibility = v
        bottom.visibility = v
    }

    private fun share() {
        val i = cur() ?: return
        val s = Intent(Intent.ACTION_SEND).setType(i.mime.ifEmpty { if (i.video) "video/*" else "image/*" })
            .putExtra(Intent.EXTRA_STREAM, i.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivity(Intent.createChooser(s, "Share")) } catch (_: Exception) {}
    }

    private fun toggleFav() {
        val i = cur() ?: return
        Media.setFav(listOf(i), !Media.isFav(i))
        drawInfo()
    }

    private fun edit() {
        val i = cur() ?: return
        val e = Intent(Intent.ACTION_EDIT).setDataAndType(i.uri, i.mime.ifEmpty { "image/*" })
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        try { startActivity(Intent.createChooser(e, "Edit with")) } catch (_: Exception) { toast("No editor app found") }
    }

    private fun delete() {
        val i = cur() ?: return
        val req = Media.trashRequest(this, listOf(i))
        if (req != null) {
            try { startIntentSenderForResult(req.intentSender, REQ_DELETE, null, 0, 0, 0) } catch (_: Exception) {}
        } else removed()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == REQ_DELETE && res == RESULT_OK) removed()
    }

    private fun removed() {
        if (pos !in items.indices) return
        items.removeAt(pos)
        setResult(RESULT_OK)
        if (items.isEmpty()) { finish(); return }
        pos = pos.coerceAtMost(items.size - 1)
        pager.adapter?.notifyDataSetChanged()
        pager.scrollToPosition(pos)
        drawInfo()
        toast(if (android.os.Build.VERSION.SDK_INT >= 30) "Moved to Recently deleted" else "Deleted")
    }

    private fun more() {
        val i = cur() ?: return
        val opts = arrayOf("ⓘ  Details", "🖼  Use as wallpaper / contact photo", "📂  Open with another app")
        AlertDialog.Builder(this).setItems(opts) { _, w ->
            when (w) {
                0 -> details(i)
                1 -> try {
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_ATTACH_DATA).setDataAndType(i.uri, i.mime.ifEmpty { "image/*" })
                        .putExtra("mimeType", i.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Use as"))
                } catch (_: Exception) {}
                else -> try {
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(i.uri, i.mime.ifEmpty { "*/*" })
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Open with"))
                } catch (_: Exception) {}
            }
        }.show()
    }

    private fun details(i: Item) {
        val lines = ArrayList<String>()
        lines.add("📄 " + i.name)
        lines.add("🕒 " + SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", Locale.getDefault()).format(Date(i.date)))
        if (i.w > 0) lines.add("📐 ${i.w} × ${i.h}" + if (i.w * i.h > 0 && !i.video) String.format(Locale.US, "  (%.1f MP)", i.w * i.h / 1e6) else "")
        lines.add("💾 " + size(i.size))
        if (i.video && i.duration > 0) lines.add("⏱ " + dur(i.duration))
        lines.add("📁 " + i.bucket)
        if (i.path.isNotEmpty()) lines.add("📍 " + i.path)
        AlertDialog.Builder(this).setTitle("Details").setMessage(lines.joinToString("\n\n")).setPositiveButton("OK", null).show()
    }

    // ===================================================================== pages

    private inner class PageAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = items.size
        override fun getItemViewType(p: Int) = if (items[p].video) 1 else 0

        override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
            val f = FrameLayout(this@ViewerActivity)
            f.layoutParams = RecyclerView.LayoutParams(MATCH, MATCH)
            if (type == 0) {
                val z = ZoomImageView(this@ViewerActivity)
                z.onTap = { toggleChrome() }
                z.onSwipeDown = { finish() }
                f.addView(z, FrameLayout.LayoutParams(MATCH, MATCH))
            } else {
                val iv = ImageView(this@ViewerActivity)
                iv.scaleType = ImageView.ScaleType.FIT_CENTER
                f.addView(iv, FrameLayout.LayoutParams(MATCH, MATCH))
                val play = label("▶", 40f, Color.WHITE, true)
                play.gravity = Gravity.CENTER
                play.background = rounded(0x66000000, dpf(40f))
                f.addView(play, FrameLayout.LayoutParams(dp(80), dp(80), Gravity.CENTER))
            }
            return object : RecyclerView.ViewHolder(f) {}
        }

        override fun onBindViewHolder(vh: RecyclerView.ViewHolder, p: Int) {
            val item = items[p]
            val f = vh.itemView as FrameLayout
            // drop a video player left from an earlier use of this page
            while (f.childCount > (if (item.video) 2 else 1)) f.removeViewAt(f.childCount - 1)
            if (!item.video) {
                val z = f.getChildAt(0) as ZoomImageView
                val max = (maxOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels) * 1.6f).toInt()
                // quick preview first (from the thumbnail cache), then the sharp picture
                Media.thumb(this@ViewerActivity, item, z, 360)
                val key = z.tag
                Thread {
                    val b = Media.full(this@ViewerActivity, item, max)
                    h.post { if (z.tag == key && b != null) { z.tag = "$key|full"; z.setImageBitmap(b) } }
                }.start()
            } else {
                val iv = f.getChildAt(0) as ImageView
                Media.thumb(this@ViewerActivity, item, iv, 720)
                val play = f.getChildAt(1)
                play.visibility = View.VISIBLE
                val start = View.OnClickListener { playVideo(f, item) }
                play.setOnClickListener(start)
                iv.setOnClickListener { toggleChrome() }
            }
        }
    }

    private fun playVideo(f: FrameLayout, item: Item) {
        f.getChildAt(1).visibility = View.GONE
        val vv = VideoView(this)
        val mc = MediaController(this)
        mc.setAnchorView(vv)
        vv.setMediaController(mc)
        vv.setVideoURI(item.uri)
        vv.setOnPreparedListener { mp: MediaPlayer -> mp.isLooping = false; vv.start(); mc.show(2500) }
        vv.setOnCompletionListener { f.getChildAt(1).visibility = View.VISIBLE; f.removeView(vv) }
        f.addView(vv, FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER))
    }

    companion object {
        const val REQ_DELETE = 51
        fun dur(ms: Long): String {
            val s = ms / 1000
            return if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
        }
    }
}
