package com.aboadam.downloader.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import kotlin.random.Random

class StarfieldView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private data class Star(val x: Float, val y: Float, val radius: Float, val alpha: Int)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private var stars: List<Star> = emptyList()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val random = Random(42)
        stars = List(80) {
            Star(
                x = random.nextFloat() * w,
                y = random.nextFloat() * h,
                radius = random.nextFloat() * 1.8f + 0.6f,
                alpha = random.nextInt(80, 235)
            )
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        stars.forEach { star ->
            paint.alpha = star.alpha
            canvas.drawCircle(star.x, star.y, star.radius, paint)
        }
    }
}
