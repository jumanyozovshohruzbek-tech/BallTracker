package com.shaxsiy.kuzatuvchi

import android.app.*
import android.content.*
import android.graphics.*
import android.hardware.display.*
import android.media.ImageReader
import android.media.projection.*
import android.os.*
import android.util.DisplayMetrics
import android.view.*
import android.widget.*
import kotlin.math.abs

class TrackerService : Service() {
    private lateinit var wm: WindowManager
    private lateinit var dot: View
    private lateinit var bar: LinearLayout
    private lateinit var dp: WindowManager.LayoutParams
    private var mp: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var ir: ImageReader? = null
    private var w = 0; private var h = 0; private var d = 0
    private var run = false
    private var ref: IntArray? = null
    private val hnd = Handler(Looper.getMainLooper())

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel("tc", "Tracker", NotificationManager.IMPORTANCE_LOW)
            )
        }
        startForeground(1, Notification.Builder(this, "tc").setContentTitle("Kuzatuvchi").setSmallIcon(android.R.drawable.ic_menu_mylocation).build())
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val m = DisplayMetrics(); wm.defaultDisplay.getRealMetrics(m)
        w = m.widthPixels; h = m.heightPixels; d = m.densityDpi
        initUI()
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        val rc = i?.getIntExtra("RESULT_CODE", Activity.RESULT_CANCELED) ?: return START_NOT_STICKY
        val dt = i.getParcelableExtra<Intent>("DATA") ?: return START_NOT_STICKY
        mp = (getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager).getMediaProjection(rc, dt)
        ir = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2)
        vd = mp?.createVirtualDisplay("SC", w, h, d, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, ir?.surface, null, null)
        return START_NOT_STICKY
    }

    private fun initUI() {
        dot = object : View(this) {
            val p1 = Paint().apply { color = Color.CYAN; style = Paint.Style.STROKE; strokeWidth = 8f }
            val p2 = Paint().apply { color = Color.RED; style = Paint.Style.FILL }
            override fun onDraw(c: Canvas) { c.drawCircle(55f, 55f, 45f, p1); c.drawCircle(55f, 55f, 8f, p2) }
        }
        val t = if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
        dp = WindowManager.LayoutParams(110, 110, t, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START; x = w / 2 - 55; y = h / 2 - 55
        }
        dot.setOnTouchListener(object : View.OnTouchListener {
            var ix = 0; var iy = 0; var tx = 0f; var ty = 0f
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                if (run) return false
                if (e.action == MotionEvent.ACTION_DOWN) { ix = dp.x; iy = dp.y; tx = e.rawX; ty = e.rawY; return true }
                if (e.action == MotionEvent.ACTION_MOVE) { dp.x = ix + (e.rawX - tx).toInt(); dp.y = iy + (e.rawY - ty).toInt(); wm.updateViewLayout(dot, dp); return true }
                return false
            }
        })
        wm.addView(dot, dp)
        bar = LinearLayout(this).apply { setBackgroundColor(Color.parseColor("#CC000000")); setPadding(12, 12, 12, 12) }
        val b1 = Button(this).apply {
            text = "KUZATISH"
            setOnClickListener {
                run = !run; ref = null
                text = if (run) "TO'XTATISH" else "KUZATISH"
                if (run) loop()
            }
        }
        val b2 = Button(this).apply { text = "X"; setOnClickListener { stopSelf() } }
        bar.addView(b1); bar.addView(b2)
        wm.addView(bar, WindowManager.LayoutParams(-2, -2, t, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.END; x = 20; y = 100
        })
    }

    private fun loop() {
        hnd.post(object : Runnable {
            override fun run() { if (run) { track(); hnd.postDelayed(this, 16) } }
        })
    }

    private fun track() {
        val img = ir?.acquireLatestImage() ?: return
        try {
            val pl = img.planes.first()
            val bmp = Bitmap.createBitmap(w + (pl.rowStride - pl.pixelStride * w) / pl.pixelStride, h, Bitmap.Config.ARGB_8888)
            bmp.copyPixelsFromBuffer(pl.buffer)
            val cx = dp.x + 55; val cy = dp.y + 55
            if (ref == null) ref = patch(bmp, cx, cy)
            else {
                var bx = cx; var by = cy; var md = Long.MAX_VALUE
                for (sy in (cy - 140)..(cy + 140) step 7) {
                    for (sx in (cx - 140)..(cx + 140) step 7) {
                        if (sx < 26 || sx >= bmp.width - 26 || sy < 26 || sy >= bmp.height - 26) continue
                        var df = 0L
                        for (dy in -24..24 step 4) for (dx in -24..24 step 4) {
                            val e = edge(bmp, sx + dx, sy + dy)
                            df += abs(e - ref!!.get((dy + 24) * 49 + (dx + 24)))
                        }
                        if (df < md) { md = df; bx = sx; by = sy }
                    }
                }
                dp.x = bx - 55; dp.y = by - 55; wm.updateViewLayout(dot, dp)
                val np = patch(bmp, bx, by)
                ref = IntArray(ref!!.size) { i -> (ref!!.get(i) * 7 + np.get(i) * 3) / 10 }
            }
            bmp.recycle()
        } finally { img.close() }
    }

    private fun patch(b: Bitmap, cx: Int, cy: Int): IntArray {
        val a = IntArray(49 * 49); var k = 0
        for (dy in -24..24) for (dx in -24..24) a.set(k++, edge(b, (cx + dx).coerceIn(1, b.width - 2), (cy + dy).coerceIn(1, b.height - 2)))
        return a
    }

    private fun edge(b: Bitmap, x: Int, y: Int): Int {
        fun l(p: Int) = ((p shr 16 and 255) * 30 + (p shr 8 and 255) * 59 + (p and 255) * 11) / 100
        return abs(l(b.getPixel(x + 1, y)) - l(b.getPixel(x - 1, y))) + abs(l(b.getPixel(x, y + 1)) - l(b.getPixel(x, y - 1)))
    }

    override fun onDestroy() { super.onDestroy(); run = false; wm.removeView(dot); wm.removeView(bar); vd?.release(); mp?.stop() }
}
