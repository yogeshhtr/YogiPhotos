package com.yogi.photos

import android.content.Context
import android.content.Intent
import android.database.ContentObserver
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private val h = Handler(Looper.getMainLooper())
    private lateinit var content: FrameLayout
    private lateinit var bar: LinearLayout
    private var tab = 0
    /** an album / collection opened from Collections: (title, items, is recently deleted) */
    private var album: Triple<String, List<Item>, Boolean>? = null
    private val selection = LinkedHashSet<Long>()
    private var loaded = false

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            h.removeCallbacks(reload)
            h.postDelayed(reload, 800)
        }
    }
    private val reload = Runnable { load() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = C.CARD
        val root = vbox()
        root.setBackgroundColor(Color.BLACK)
        content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
        bar = hbox()
        bar.setBackgroundColor(C.CARD)
        bar.setPadding(0, dp(6), 0, dp(8))
        root.addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))
        setContentView(root)
        try { contentResolver.registerContentObserver(MediaStore.Files.getContentUri("external"), true, observer) } catch (_: Exception) {}
        if (Media.canRead(this)) load() else show()
    }

    override fun onDestroy() {
        try { contentResolver.unregisterContentObserver(observer) } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun load() {
        Thread {
            Media.load(this)
            h.post {
                loaded = true
                // keep an open album up to date
                album?.let { a -> if (!a.third) album = Triple(a.first, filterLike(a.first), false) }
                show()
            }
        }.start()
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(req: Int, perms: Array<out String>, res: IntArray) {
        super.onRequestPermissionsResult(req, perms, res)
        if (Media.canRead(this)) load() else show()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            selection.isNotEmpty() -> { selection.clear(); show() }
            album != null -> { album = null; show() }
            tab != 0 -> { tab = 0; show() }
            else -> super.onBackPressed()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (res == RESULT_OK) { selection.clear(); load() } else show()
    }

    private fun drawBar() {
        bar.removeAllViews()
        for ((i, n) in listOf("Photos", "Collections").withIndex()) {
            val t = label(n, 15f, if (i == tab) Color.WHITE else C.SUB, i == tab)
            t.gravity = Gravity.CENTER
            t.setPadding(0, dp(8), 0, dp(8))
            t.setOnClickListener { tab = i; album = null; selection.clear(); show() }
            bar.addView(t, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
    }

    private fun show() {
        drawBar()
        content.removeAllViews()
        if (!Media.canRead(this)) {
            val col = vbox()
            col.gravity = Gravity.CENTER
            col.setPadding(dp(30), 0, dp(30), 0)
            col.addView(label("🖼", 56f).apply { gravity = Gravity.CENTER })
            col.addView(label("Allow Yogi Photos to see your photos and videos", 18f, Color.WHITE, true).apply { gravity = Gravity.CENTER }.lin(t = dp(10)))
            col.addView(label("They stay on your phone. Nothing is uploaded.", 14f, C.SUB).apply { gravity = Gravity.CENTER }.lin(t = dp(6), b = dp(18)))
            col.addView(button("Allow") { Media.ask(this) })
            content.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
            return
        }
        val a = album
        when {
            a != null -> grid(a.first, a.second, back = true, trash = a.third)
            tab == 0 -> grid("Photos", Media.all, back = false, trash = false, memories = true)
            else -> collections()
        }
    }

    // ===================================================================== photo grid

    private val COLS = listOf(2, 3, 4, 6, 8)
    private fun cols(): Int = Store.int("cols", 4).let { if (it in COLS) it else 4 }

    /** rows: 0 title · 1 memories · 2 date header · 3 photo */
    private class Row(val type: Int, val text: String = "", val item: Item? = null, val index: Int = -1)

    private fun headerText(t: Long, months: Boolean): String {
        val c = Calendar.getInstance()
        val now = Calendar.getInstance()
        c.timeInMillis = t
        if (months) return SimpleDateFormat(if (c.get(Calendar.YEAR) == now.get(Calendar.YEAR)) "MMMM" else "MMMM yyyy", Locale.getDefault()).format(Date(t))
        val days = ((startOfDay(now.timeInMillis) - startOfDay(t)) / 86400000L).toInt()
        return when {
            days == 0 -> "Today"
            days == 1 -> "Yesterday"
            c.get(Calendar.YEAR) == now.get(Calendar.YEAR) -> SimpleDateFormat("EEE, d MMM", Locale.getDefault()).format(Date(t))
            else -> SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(t))
        }
    }

    private fun startOfDay(t: Long): Long {
        val c = Calendar.getInstance()
        c.timeInMillis = t
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    private fun buildRows(title: String, items: List<Item>, memories: Boolean, cols: Int): List<Row> {
        val out = ArrayList<Row>()
        out.add(Row(0, title))
        if (memories && onThisDay().isNotEmpty()) out.add(Row(1))
        val months = cols >= 6
        var last = ""
        for ((i, it) in items.withIndex()) {
            val ht = headerText(it.date, months)
            if (ht != last) { out.add(Row(2, ht)); last = ht }
            out.add(Row(3, item = it, index = i))
        }
        return out
    }

    /** Photos taken on this day in earlier years: (years ago, items). */
    private fun onThisDay(): List<Pair<Int, List<Item>>> {
        val now = Calendar.getInstance()
        val c = Calendar.getInstance()
        return Media.all.filter {
            c.timeInMillis = it.date
            c.get(Calendar.MONTH) == now.get(Calendar.MONTH) && c.get(Calendar.DAY_OF_MONTH) == now.get(Calendar.DAY_OF_MONTH) &&
                c.get(Calendar.YEAR) < now.get(Calendar.YEAR)
        }.groupBy { c.timeInMillis = it.date; now.get(Calendar.YEAR) - c.get(Calendar.YEAR) }.toList().sortedBy { it.first }
    }

    private fun grid(title: String, items: List<Item>, back: Boolean, trash: Boolean, memories: Boolean = false) {
        val frame = PinchFrame(this)
        val rv = RecyclerView(this)
        var cols = cols()
        var rows = buildRows(title, items, memories && selection.isEmpty(), cols)
        val glm = GridLayoutManager(this, cols)
        glm.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(p: Int): Int = if (rows.getOrNull(p)?.type == 3) 1 else glm.spanCount
        }
        rv.layoutManager = glm
        rv.setHasFixedSize(true)
        rv.itemAnimator = null
        rv.setItemViewCacheSize(30)
        val selBar = hbox()
        val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = rows.size
            override fun getItemViewType(p: Int) = rows[p].type
            override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
                val v: View = when (type) {
                    0 -> vbox().apply {
                        setPadding(dp(if (back) 6 else 20), dp(34), dp(20), dp(10))
                        val r = hbox()
                        if (back) r.addView(label("‹", 32f, Color.WHITE, true).apply {
                            setPadding(dp(12), 0, dp(10), 0)
                            setOnClickListener { album = null; selection.clear(); show() }
                        })
                        r.addView(label("", 30f, Color.WHITE, true))
                        addView(r)
                        addView(label("", 13f, C.SUB).apply { setPadding(dp(if (back) 14 else 0), 0, 0, 0) })
                    }
                    1 -> HorizontalScrollView(this@MainActivity).apply { isHorizontalScrollBarEnabled = false }
                    2 -> label("", 14f, Color.WHITE, true).apply { setPadding(dp(16), dp(18), dp(16), dp(8)) }
                    else -> Cell(this@MainActivity)
                }
                v.layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
                return object : RecyclerView.ViewHolder(v) {}
            }

            override fun onBindViewHolder(vh: RecyclerView.ViewHolder, p: Int) {
                val r = rows[p]
                when (r.type) {
                    0 -> {
                        val v = vh.itemView as LinearLayout
                        val row = v.getChildAt(0) as LinearLayout
                        (row.getChildAt(row.childCount - 1) as TextView).text = r.text
                        val photos = items.count { !it.video }
                        (v.getChildAt(1) as TextView).text = "$photos photos · ${items.size - photos} videos" +
                            if (trash) "\nKept for 30 days, then deleted for good. Hold to select." else ""
                    }
                    1 -> {
                        val hs = vh.itemView as HorizontalScrollView
                        hs.removeAllViews()
                        val row = hbox()
                        row.setPadding(dp(12), 0, dp(12), dp(6))
                        for ((years, list) in onThisDay()) {
                            val card = FrameLayout(this@MainActivity)
                            card.background = rounded(C.CARD2, dpf(18f))
                            card.clipToOutline = true
                            val iv = ImageView(this@MainActivity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                            card.addView(iv, FrameLayout.LayoutParams(MATCH, MATCH))
                            Media.thumb(this@MainActivity, list.first(), iv, dp(160))
                            val t = label((if (years == 1) "1 year ago" else "$years years ago") + "\n${list.size} items", 14f, Color.WHITE, true)
                            t.setShadowLayer(8f, 0f, 1f, Color.BLACK)
                            t.setPadding(dp(12), 0, dp(12), dp(10))
                            card.addView(t, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.START))
                            card.setOnClickListener { album = Triple("On this day · " + (if (years == 1) "1 year ago" else "$years years ago"), list, false); show() }
                            row.addView(card, LinearLayout.LayoutParams(dp(150), dp(190)).apply { rightMargin = dp(10) })
                        }
                        hs.addView(row)
                    }
                    2 -> (vh.itemView as TextView).text = r.text
                    else -> {
                        val c = vh.itemView as Cell
                        val item = r.item ?: return
                        c.bind(item, selection.contains(item.id), selection.isNotEmpty(), Media.isFav(item), rv.width / glm.spanCount)
                        c.setOnClickListener {
                            when {
                                selection.isNotEmpty() || trash -> { if (!selection.remove(item.id)) selection.add(item.id); notifyItemChanged(p); drawSel() }
                                else -> openViewer(items, r.index)
                            }
                        }
                        c.setOnLongClickListener {
                            if (!selection.remove(item.id)) selection.add(item.id)
                            notifyDataSetChanged()
                            drawSel()
                            true
                        }
                    }
                }
            }

            fun drawSel() {
                selBar.removeAllViews()
                selBar.visibility = if (selection.isEmpty()) View.GONE else View.VISIBLE
                if (selection.isEmpty()) return
                val picked = items.filter { selection.contains(it.id) }
                selBar.addView(label("✕", 20f, Color.WHITE, true).apply { setPadding(dp(14), dp(6), dp(12), dp(6)); setOnClickListener { selection.clear(); notifyDataSetChanged(); drawSel() } })
                selBar.addView(label("${selection.size} selected", 16f, Color.WHITE, true).lin(0, WRAP, 1f))
                fun act(icon: String, f: () -> Unit) = selBar.addView(label(icon, 20f, Color.WHITE).apply { setPadding(dp(12), dp(6), dp(12), dp(6)); setOnClickListener { f() } })
                if (trash) {
                    act("↩") { request(Media.trashRequest(this@MainActivity, picked, trash = false)) }
                    act("🗑") { request(Media.deleteForeverRequest(this@MainActivity, picked)) }
                } else {
                    act("📤") { shareMany(picked) }
                    act(if (picked.all { Media.isFav(it) }) "♥" else "♡") {
                        Media.setFav(picked, !picked.all { Media.isFav(it) })
                        notifyDataSetChanged(); drawSel()
                    }
                    act("🗑") { request(Media.trashRequest(this@MainActivity, picked)) }
                }
                act("☑") { selection.addAll(items.map { it.id }); notifyDataSetChanged(); drawSel() }
            }
        }
        rv.adapter = adapter
        frame.addView(rv, FrameLayout.LayoutParams(MATCH, MATCH))
        selBar.background = rounded(0xF2202020.toInt(), dpf(22f))
        selBar.setPadding(dp(4), dp(6), dp(8), dp(6))
        frame.addView(selBar, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM).apply { setMargins(dp(12), 0, dp(12), dp(12)) })
        adapter.drawSel()
        // pinch to see more or fewer photos per row (like OnePlus / Google Photos)
        frame.onPinch = { bigger ->
            val i = COLS.indexOf(cols)
            val n = if (bigger) COLS.getOrNull(i - 1) else COLS.getOrNull(i + 1)
            if (n != null) {
                val first = glm.findFirstVisibleItemPosition()
                val anchor = rows.getOrNull(first)?.item?.id
                cols = n
                Store.setInt("cols", n)
                rows = buildRows(title, items, memories && selection.isEmpty(), n)
                glm.spanCount = n
                adapter.notifyDataSetChanged()
                val to = rows.indexOfFirst { it.item?.id == anchor }
                if (to >= 0) glm.scrollToPositionWithOffset(to, dp(80))
            }
        }
        if (items.isEmpty() && loaded) {
            frame.addView(label(if (trash) "Nothing deleted recently" else "No photos here yet", 15f, C.SUB).apply { gravity = Gravity.CENTER },
                FrameLayout.LayoutParams(MATCH, MATCH))
        }
        content.addView(frame, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    private fun openViewer(items: List<Item>, index: Int) {
        Media.viewing = items
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(this, ViewerActivity::class.java).putExtra("pos", index), 9)
    }

    private fun shareMany(list: List<Item>) {
        val s = if (list.size == 1) Intent(Intent.ACTION_SEND).setType(list[0].mime.ifEmpty { "image/*" }).putExtra(Intent.EXTRA_STREAM, list[0].uri)
        else Intent(Intent.ACTION_SEND_MULTIPLE).setType(if (list.all { !it.video }) "image/*" else "*/*")
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList<Uri>(list.map { it.uri }))
        s.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try { startActivity(Intent.createChooser(s, "Share")) } catch (_: Exception) {}
    }

    private fun request(pi: android.app.PendingIntent?) {
        if (pi == null) { selection.clear(); load(); return }
        try {
            @Suppress("DEPRECATION")
            startIntentSenderForResult(pi.intentSender, 10, null, 0, 0, 0)
        } catch (_: Exception) {
        }
    }

    // ===================================================================== collections

    private fun filterLike(title: String): List<Item> = when (title) {
        "Favourites" -> Media.all.filter { Media.isFav(it) }
        "Videos" -> Media.all.filter { it.video }
        "Screenshots" -> Media.all.filter { it.bucket.contains("screenshot", true) || it.path.contains("/Screenshots/") }
        else -> Media.all.filter { it.bucket == title }
    }

    private fun collections() {
        val sv = ScrollView(this)
        val col = vbox()
        col.setPadding(0, dp(34), 0, dp(20))
        sv.addView(col)
        content.addView(sv)
        col.addView(label("Collections", 30f, Color.WHITE, true).apply { setPadding(dp(20), 0, dp(20), dp(10)) })
        val specials = ArrayList<Triple<String, String, () -> Unit>>()
        specials.add(Triple("♥", "Favourites") { album = Triple("Favourites", filterLike("Favourites"), false); show() })
        specials.add(Triple("🎬", "Videos") { album = Triple("Videos", filterLike("Videos"), false); show() })
        specials.add(Triple("📸", "Screenshots") { album = Triple("Screenshots", filterLike("Screenshots"), false); show() })
        if (Build.VERSION.SDK_INT >= 30) specials.add(Triple("🗑", "Recently deleted") {
            Thread {
                val t = Media.load(this, trashed = true)
                h.post { album = Triple("Recently deleted", t, true); show() }
            }.start()
        })
        val sr = hbox()
        sr.setPadding(dp(12), 0, dp(12), dp(8))
        for ((icon, name, go) in specials) {
            val c = vbox()
            c.gravity = Gravity.CENTER
            c.background = ripple(C.CARD, 18f)
            c.setPadding(0, dp(14), 0, dp(12))
            c.addView(label(icon, 24f, if (icon == "♥") C.RED else Color.WHITE).apply { gravity = Gravity.CENTER })
            c.addView(label(name, 12f, Color.WHITE).apply { gravity = Gravity.CENTER; maxLines = 1 }.lin(t = dp(4)))
            c.setOnClickListener { go() }
            sr.addView(c, LinearLayout.LayoutParams(0, WRAP, 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        }
        col.addView(sr)
        col.addView(label("Albums", 18f, Color.WHITE, true).apply { setPadding(dp(20), dp(14), dp(20), dp(6)) })
        val buckets = Media.all.groupBy { it.bucket }.toList()
            .sortedWith(compareBy<Pair<String, List<Item>>> { if (it.first.equals("Camera", true)) 0 else 1 }.thenByDescending { it.second.size })
        val w = (resources.displayMetrics.widthPixels - dp(48)) / 2
        var row: LinearLayout? = null
        for ((i, b) in buckets.withIndex()) {
            if (i % 2 == 0) {
                row = hbox()
                row.setPadding(dp(16), 0, dp(16), 0)
                col.addView(row)
            }
            val c = vbox()
            val iv = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            iv.background = rounded(C.CARD2, dpf(18f))
            iv.clipToOutline = true
            c.addView(iv, LinearLayout.LayoutParams(w, w))
            Media.thumb(this, b.second.first(), iv, w / 2)
            c.addView(label(b.first, 14f, Color.WHITE, true).apply { maxLines = 1 }.lin(t = dp(6)))
            c.addView(label("${b.second.size}", 12f, C.SUB).lin(b = dp(12)))
            c.setOnClickListener { album = Triple(b.first, b.second, false); show() }
            row?.addView(c, LinearLayout.LayoutParams(0, WRAP, 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        }
    }
}

/** A square photo cell: picture, video length, favourite heart and selection tick. */
class Cell(ctx: Context) : FrameLayout(ctx) {
    private val iv = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(0xFF1A1A1A.toInt()) }
    private val dur = ctx.label("", 11f, Color.WHITE, true).apply { setShadowLayer(6f, 0f, 1f, Color.BLACK) }
    private val heart = ctx.label("♥", 12f, Color.WHITE).apply { setShadowLayer(6f, 0f, 1f, Color.BLACK) }
    private val tick = ctx.label("", 13f, Color.WHITE, true).apply { gravity = Gravity.CENTER }

    init {
        setPadding(1, 1, 1, 1)
        addView(iv, LayoutParams(MATCH, MATCH))
        addView(dur, LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, ctx.dp(6), ctx.dp(4)) })
        addView(heart, LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.START).apply { setMargins(ctx.dp(6), 0, 0, ctx.dp(4)) })
        addView(tick, LayoutParams(ctx.dp(22), ctx.dp(22), Gravity.TOP or Gravity.END).apply { setMargins(0, ctx.dp(6), ctx.dp(6), 0) })
    }

    override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, w)

    fun bind(item: Item, checked: Boolean, selecting: Boolean, fav: Boolean, px: Int) {
        Media.thumb(context, item, iv, (px.coerceAtLeast(120)).coerceAtMost(480))
        dur.visibility = if (item.video) VISIBLE else GONE
        if (item.video) dur.text = "▶ " + ViewerActivity.dur(item.duration)
        heart.visibility = if (fav) VISIBLE else GONE
        tick.visibility = if (selecting) VISIBLE else GONE
        tick.text = if (checked) "✓" else ""
        tick.background = if (checked) rounded(C.RED, context.dpf(11f)) else rounded(0x33000000, context.dpf(11f), context.dp(2), Color.WHITE)
        iv.scaleX = if (checked) 0.88f else 1f
        iv.scaleY = if (checked) 0.88f else 1f
    }
}

/** Notices a two-finger pinch over the grid: spread = bigger photos, pinch = smaller. */
class PinchFrame(ctx: Context) : FrameLayout(ctx) {
    var onPinch: ((Boolean) -> Unit)? = null
    private var total = 1f
    private var pinching = false
    private val det = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(d: ScaleGestureDetector): Boolean { total = 1f; pinching = true; return true }
        override fun onScale(d: ScaleGestureDetector): Boolean {
            total *= d.scaleFactor
            if (total > 1.3f) { onPinch?.invoke(true); total = 1f }
            else if (total < 0.77f) { onPinch?.invoke(false); total = 1f }
            return true
        }
        override fun onScaleEnd(d: ScaleGestureDetector) { pinching = false }
    })

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        det.onTouchEvent(e)
        return super.dispatchTouchEvent(e)
    }

    override fun onInterceptTouchEvent(e: MotionEvent): Boolean = pinching || e.pointerCount > 1

    override fun onTouchEvent(e: MotionEvent): Boolean = true
}
