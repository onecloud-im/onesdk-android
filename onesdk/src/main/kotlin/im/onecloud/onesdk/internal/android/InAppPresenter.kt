package im.onecloud.onesdk.internal.android

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import im.onecloud.onesdk.R
import im.onecloud.onesdk.internal.ColorParser
import im.onecloud.onesdk.internal.HtmlInjector
import im.onecloud.onesdk.internal.InAppActionPlan
import im.onecloud.onesdk.internal.InAppActionPlanner
import im.onecloud.onesdk.internal.InAppButton
import im.onecloud.onesdk.internal.InAppLayouts
import im.onecloud.onesdk.internal.InAppMessage
import im.onecloud.onesdk.internal.SdkLog
import java.lang.ref.WeakReference
import kotlin.math.min

/**
 * 인앱 메시지를 현재 Activity 의 decor view 위에 일반 View 로 그린다(Compose 의존 없음).
 * 메인 스레드에서만 부른다. 한 번에 하나만 보인다.
 */
internal class InAppPresenter(private val callbacks: Callbacks) {

    interface Callbacks {
        fun onShown(message: InAppMessage)
        fun onAction(activity: Activity, message: InAppMessage, plan: InAppActionPlan)
        fun onHtmlTrack(name: String, props: Map<String, Any?>?)
        fun onHtmlSetTags(tags: Map<String, Any?>)
    }

    private class Showing(
        val activity: WeakReference<Activity>,
        val root: FrameLayout,
        val message: InAppMessage,
        val webView: WebView?,
    ) {
        var backCallback: Any? = null
    }

    private var current: Showing? = null

    val isShowing: Boolean get() = current != null

    fun show(activity: Activity, message: InAppMessage): Boolean {
        current?.let { c ->
            val a = c.activity.get()
            if (a != null && !a.isFinishing && c.root.parent != null) return false
            current = null // 화면이 사라졌는데 남아 있던 상태
        }
        if (activity.isFinishing || activity.isDestroyed) return false
        val decor = activity.window?.decorView as? ViewGroup ?: return false
        val built = try {
            build(activity, message)
        } catch (t: Throwable) {
            SdkLog.logger.e("인앱 메시지를 그리지 못했습니다(id=${message.id})", t)
            return false
        }
        val showing = Showing(WeakReference(activity), built.first, message, built.second)
        decor.addView(showing.root, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        ViewCompat.requestApplyInsets(showing.root)
        current = showing
        if (message.layout !in InAppLayouts.BANNERS) registerBack(activity, showing)
        showing.root.alpha = 0f
        showing.root.animate().alpha(1f).setDuration(180L).start()
        callbacks.onShown(message)
        return true
    }

    /** 보고 없이 닫는다 */
    fun dismiss() {
        val c = current ?: return
        current = null
        unregisterBack(c)
        val root = c.root
        root.animate().alpha(0f).setDuration(150L).withEndAction {
            (root.parent as? ViewGroup)?.removeView(root)
            c.webView?.let {
                try {
                    it.destroy()
                } catch (_: Throwable) {
                }
            }
        }.start()
    }

    fun onActivityDestroyed(activity: Activity) {
        if (current?.activity?.get() === activity) current = null
    }

    private fun perform(message: InAppMessage, plan: InAppActionPlan) {
        val c = current ?: return
        if (c.message !== message) return
        val activity = c.activity.get()
        if (plan.closeView) dismiss()
        if (activity != null) callbacks.onAction(activity, message, plan)
    }

    // ───────────────────────── 그리기 ─────────────────────────

    private fun build(activity: Activity, msg: InAppMessage): Pair<FrameLayout, WebView?> {
        val bg = ColorParser.parse(msg.background) ?: Color.WHITE
        val fg = ColorParser.parse(msg.textColor) ?: DEFAULT_TEXT
        val root = FrameLayout(activity)
        val isBanner = msg.layout in InAppLayouts.BANNERS
        // 배너는 아래 화면 터치를 막지 않는다
        root.isClickable = !isBanner
        var web: WebView? = null

        when (msg.layout) {
            InAppLayouts.MODAL -> {
                root.setBackgroundColor(DIM)
                root.setOnClickListener { perform(msg, InAppActionPlanner.forClose(msg)) }
                val r = dp(activity, 16f).toFloat()
                val card = card(activity, msg, bg, fg, r, r, scroll = true)
                val width = min(activity.resources.displayMetrics.widthPixels - dp(activity, 48f), dp(activity, 360f))
                root.addView(card, FrameLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
                applyInsets(root, null)
            }
            InAppLayouts.BOTTOM_SHEET -> {
                root.setBackgroundColor(DIM)
                root.setOnClickListener { perform(msg, InAppActionPlanner.forClose(msg)) }
                val card = card(activity, msg, bg, fg, dp(activity, 20f).toFloat(), 0f, scroll = true)
                root.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
                applyInsets(root, card)
            }
            InAppLayouts.FULL_SCREEN -> {
                root.setBackgroundColor(bg)
                val scroll = ScrollView(activity).apply { isFillViewport = true }
                val column = content(activity, msg, fg, bg, closeSpace = false)
                column.gravity = Gravity.CENTER_VERTICAL
                scroll.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                root.addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                if (msg.closeButton) {
                    val size = dp(activity, 48f)
                    root.addView(closeButton(activity, msg, fg, bg), FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.END))
                }
                applyInsets(root, null)
            }
            InAppLayouts.BANNER_TOP, InAppLayouts.BANNER_BOTTOM -> {
                val card = banner(activity, msg, bg, fg)
                val m = dp(activity, 12f)
                val gravity = if (msg.layout == InAppLayouts.BANNER_TOP) Gravity.TOP else Gravity.BOTTOM
                root.addView(
                    card,
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, gravity).apply {
                        setMargins(m, m, m, m)
                    },
                )
                applyInsets(root, null)
            }
            InAppLayouts.HTML -> {
                root.setBackgroundColor(DIM)
                web = htmlView(activity, msg)
                root.addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                if (msg.closeButton) {
                    val size = dp(activity, 44f)
                    root.addView(closeButton(activity, msg, DEFAULT_TEXT, Color.WHITE), FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.END))
                }
                applyInsets(root, null)
            }
            else -> throw IllegalArgumentException("지원하지 않는 레이아웃: ${msg.layout}")
        }
        return root to web
    }

    /** 시스템 바 · 노치 영역을 피한다. bottomTarget 이 있으면 아래 여백은 그 뷰 안쪽에 준다(바텀 시트) */
    private fun applyInsets(root: View, bottomTarget: View?) {
        val baseBottom = bottomTarget?.paddingBottom ?: 0
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            if (bottomTarget == null) {
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                v.setPadding(bars.left, bars.top, bars.right, 0)
                bottomTarget.setPadding(bottomTarget.paddingLeft, bottomTarget.paddingTop, bottomTarget.paddingRight, baseBottom + bars.bottom)
            }
            insets
        }
    }

    private fun card(activity: Activity, msg: InAppMessage, bg: Int, fg: Int, topRadius: Float, bottomRadius: Float, scroll: Boolean): FrameLayout {
        val card = FrameLayout(activity)
        card.isClickable = true // 카드 안 누름이 바깥(닫기)으로 새지 않게
        card.background = GradientDrawable().apply {
            setColor(bg)
            cornerRadii = floatArrayOf(topRadius, topRadius, topRadius, topRadius, bottomRadius, bottomRadius, bottomRadius, bottomRadius)
        }
        card.elevation = dp(activity, 8f).toFloat()
        card.clipToOutline = true
        val column = content(activity, msg, fg, bg, closeSpace = msg.closeButton)
        if (scroll) {
            val sv = ScrollView(activity)
            sv.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            card.addView(sv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        } else {
            card.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        if (msg.closeButton) {
            val size = dp(activity, 40f)
            card.addView(closeButton(activity, msg, fg, bg), FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.END))
        }
        return card
    }

    private fun content(activity: Activity, msg: InAppMessage, fg: Int, bg: Int, closeSpace: Boolean): LinearLayout {
        val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        msg.image?.let { url ->
            val iv = ImageView(activity).apply {
                adjustViewBounds = true
                scaleType = ImageView.ScaleType.CENTER_CROP
                maxHeight = dp(activity, 280f)
            }
            column.addView(iv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            ImageLoader.loadInto(iv, url, activity.resources.displayMetrics.widthPixels)
        }
        val pad = dp(activity, 20f)
        val inner = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, dp(activity, 16f))
        }
        msg.title?.let { title ->
            inner.addView(
                TextView(activity).apply {
                    text = title
                    setTextColor(fg)
                    textSize = 18f
                    setTypeface(typeface, Typeface.BOLD)
                    if (closeSpace && msg.image == null) setPadding(0, 0, dp(activity, 28f), 0)
                },
            )
        }
        msg.body?.let { body ->
            inner.addView(
                TextView(activity).apply {
                    text = body
                    setTextColor(withAlpha(fg, 0xD9))
                    textSize = 15f
                    setLineSpacing(0f, 1.15f)
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = if (msg.title != null) dp(activity, 6f) else 0
                },
            )
        }
        msg.buttons.forEachIndexed { i, b ->
            inner.addView(
                buttonView(activity, msg, b, fg, bg),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(activity, if (i == 0) 16f else 8f)
                },
            )
        }
        column.addView(inner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return column
    }

    private fun buttonView(activity: Activity, msg: InAppMessage, b: InAppButton, fg: Int, bg: Int): TextView {
        val radius = dp(activity, 10f).toFloat()
        return TextView(activity).apply {
            text = b.label
            gravity = Gravity.CENTER
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            minHeight = dp(activity, 46f)
            setPadding(dp(activity, 16f), dp(activity, 10f), dp(activity, 16f), dp(activity, 10f))
            when (b.style) {
                "secondary" -> {
                    setTextColor(fg)
                    background = GradientDrawable().apply {
                        setColor(Color.TRANSPARENT)
                        setStroke(dp(activity, 1f), withAlpha(fg, 0x66))
                        cornerRadius = radius
                    }
                }
                "link" -> {
                    setTextColor(fg)
                    paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
                    typeface = Typeface.DEFAULT
                }
                else -> {
                    setTextColor(bg)
                    background = GradientDrawable().apply {
                        setColor(fg)
                        cornerRadius = radius
                    }
                }
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { perform(msg, InAppActionPlanner.forButton(msg, b)) }
        }
    }

    private fun closeButton(activity: Activity, msg: InAppMessage, fg: Int, bg: Int): TextView = TextView(activity).apply {
        text = "✕"
        gravity = Gravity.CENTER
        textSize = 16f
        setTextColor(fg)
        contentDescription = activity.getString(R.string.onesdk_close)
        val m = dp(activity, 6f)
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(withAlpha(bg, 0xCC))
        }
        setPadding(m, m, m, m)
        isClickable = true
        isFocusable = true
        setOnClickListener { perform(msg, InAppActionPlanner.forClose(msg)) }
    }

    private fun banner(activity: Activity, msg: InAppMessage, bg: Int, fg: Int): FrameLayout {
        val card = FrameLayout(activity)
        card.isClickable = true
        card.background = GradientDrawable().apply {
            setColor(bg)
            cornerRadius = dp(activity, 14f).toFloat()
        }
        card.elevation = dp(activity, 6f).toFloat()
        card.clipToOutline = true
        val pad = dp(activity, 14f)
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad, if (msg.closeButton) dp(activity, 40f) else pad, pad)
        }
        msg.image?.let { url ->
            val size = dp(activity, 48f)
            val iv = ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
            row.addView(iv, LinearLayout.LayoutParams(size, size).apply { marginEnd = dp(activity, 12f) })
            ImageLoader.loadInto(iv, url, size * 2)
        }
        val texts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        msg.title?.let {
            texts.addView(
                TextView(activity).apply {
                    text = it
                    setTextColor(fg)
                    textSize = 15f
                    setTypeface(typeface, Typeface.BOLD)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
            )
        }
        msg.body?.let {
            texts.addView(
                TextView(activity).apply {
                    text = it
                    setTextColor(withAlpha(fg, 0xD9))
                    textSize = 13f
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                },
            )
        }
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(row, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        if (msg.closeButton) {
            val size = dp(activity, 36f)
            card.addView(closeButton(activity, msg, fg, bg), FrameLayout.LayoutParams(size, size, Gravity.CENTER_VERTICAL or Gravity.END))
        }
        // 배너를 누르면 첫 버튼 동작
        msg.buttons.firstOrNull()?.let { first ->
            card.setOnClickListener { perform(msg, InAppActionPlanner.forButton(msg, first)) }
        }
        return card
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun htmlView(activity: Activity, msg: InAppMessage): WebView {
        val web = WebView(activity)
        web.setBackgroundColor(Color.TRANSPARENT)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = false
        web.addJavascriptInterface(HtmlInAppBridge(htmlListener(msg)), HtmlInjector.NATIVE_NAME)
        web.webViewClient = object : WebViewClient() {
            @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                perform(msg, InAppActionPlanner.forHtmlOpenUrl(url))
                return true
            }
        }
        web.loadDataWithBaseURL(null, HtmlInjector.inject(msg.html ?: ""), "text/html", "utf-8", null)
        return web
    }

    private fun htmlListener(msg: InAppMessage) = object : HtmlInAppBridge.Listener {
        override fun onTrack(name: String, props: Map<String, Any?>?) = callbacks.onHtmlTrack(name, props)
        override fun onSetTags(tags: Map<String, Any?>) = callbacks.onHtmlSetTags(tags)
        override fun onOpenUrl(url: String) = perform(msg, InAppActionPlanner.forHtmlOpenUrl(url))
        override fun onClose(days: Int?) = perform(msg, InAppActionPlanner.forHtmlClose(days))
        override fun onRequestPush() = perform(msg, InAppActionPlanner.forHtmlRequestPush())
        override fun onAction(name: String, data: Map<String, Any?>) = perform(msg, InAppActionPlanner.forHtmlAction(name, data))
    }

    // ───────────────────────── 뒤로 가기 ─────────────────────────

    private fun registerBack(activity: Activity, showing: Showing) {
        val onBack = { perform(showing.message, InAppActionPlanner.forClose(showing.message)) }
        val keyListener = View.OnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) onBack()
                true
            } else {
                false
            }
        }
        showing.root.isFocusableInTouchMode = true
        showing.root.setOnKeyListener(keyListener)
        showing.webView?.setOnKeyListener(keyListener)
        showing.root.requestFocus()
        if (Build.VERSION.SDK_INT >= 33) {
            showing.backCallback = try {
                Api33.register(activity, onBack)
            } catch (t: Throwable) {
                null
            }
        }
    }

    private fun unregisterBack(showing: Showing) {
        val cb = showing.backCallback ?: return
        val activity = showing.activity.get() ?: return
        if (Build.VERSION.SDK_INT >= 33) {
            try {
                Api33.unregister(activity, cb)
            } catch (_: Throwable) {
            }
        }
    }

    @RequiresApi(33)
    private object Api33 {
        fun register(activity: Activity, onBack: () -> Unit): Any {
            val cb = OnBackInvokedCallback { onBack() }
            activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, cb)
            return cb
        }

        fun unregister(activity: Activity, cb: Any) {
            (cb as? OnBackInvokedCallback)?.let { activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
        }
    }

    private companion object {
        const val DIM = 0x99000000.toInt()
        const val DEFAULT_TEXT = 0xFF111111.toInt()

        fun dp(context: Context, value: Float): Int = (value * context.resources.displayMetrics.density + 0.5f).toInt()

        fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)
    }
}
