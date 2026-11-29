package com.rafaelzen.vrzen.library

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout

/** As tall as it is wide: gives the gallery its square tiles. */
class SquareFrameLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) :
    FrameLayout(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        super.onMeasure(widthMeasureSpec, widthMeasureSpec)
}
