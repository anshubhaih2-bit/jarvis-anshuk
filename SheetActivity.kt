package com.anshu.jarvis

import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager

/**
 * The small JARVIS panel that rises from the bottom (like Gemini) when you say "Hello Jarvis" with Live mode ON.
 * It is the same screen/brain as MainActivity (same index.html), just in a translucent window covering the
 * bottom ~42% of the screen, so the app you were using stays visible behind it.
 * It closes by itself when the conversation ends, when you tap outside it, or when another app comes to the front.
 */
class SheetActivity : MainActivity() {
    override val sheet: Boolean get() = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val h = (resources.displayMetrics.heightPixels * 0.42).toInt()
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, h)
        window.setGravity(Gravity.BOTTOM)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        )
        web.setBackgroundColor(Color.TRANSPARENT)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_OUTSIDE) { finish(); return true }
        return super.onTouchEvent(event)
    }

    override fun onPause() {
        super.onPause()
        if (!isChangingConfigurations) finish()
    }
}
