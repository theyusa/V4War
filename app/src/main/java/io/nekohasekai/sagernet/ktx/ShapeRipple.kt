package io.nekohasekai.sagernet.ktx

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.ShapeAppearanceModel

/** Pixel radii match the surface, including unequal ends in grouped rows. */
internal fun shapeRipple(color: Int, top: Float, bottom: Float = top, content: Drawable? = null): RippleDrawable {
    val model = ShapeAppearanceModel.builder()
        .setTopLeftCornerSize(top).setTopRightCornerSize(top)
        .setBottomLeftCornerSize(bottom).setBottomRightCornerSize(bottom)
        .build()
    val mask = MaterialShapeDrawable(model).apply { fillColor = ColorStateList.valueOf(Color.WHITE) }
    return RippleDrawable(ColorStateList.valueOf(color), content, mask)
}
