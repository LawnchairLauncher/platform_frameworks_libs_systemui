package app.lawnchair.icons

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.os.Build
import com.android.launcher3.icons.ClockDrawableWrapper

interface IconPackDrawable {
    val isFromIconPack: Boolean
}

interface MonochromeSourceDrawable {
    var monochromeSource: Drawable?
}

open class ExtendedBitmapDrawable(
    res: Resources,
    bitmap: Bitmap,
    override val isFromIconPack: Boolean,
) : BitmapDrawable(res, bitmap), IconPackDrawable, MonochromeSourceDrawable {

    var monochrome: Drawable? = null
    override var monochromeSource: Drawable? = null

    companion object {

        fun wrap(res: Resources, drawable: Drawable?, isFromIconPack: Boolean): Drawable? {
            return when (drawable) {
                null, is AdaptiveIconDrawable -> drawable
                is BitmapDrawable -> ExtendedBitmapDrawable(res, drawable.bitmap, isFromIconPack)
                // e.g. vectors, keep isFromIconPack so they don't get wrapped in an adaptive icon
                else -> MonochromeDrawableWrapper(drawable, null, isFromIconPack)
            }
        }

        @JvmStatic
        fun getMonochromeLayer(drawable: Drawable?): Drawable? = when (drawable) {
            is AdaptiveIconDrawable -> (drawable as? CustomAdaptiveIconDrawable)?.monochrome
                ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) drawable.monochrome else null
            is ExtendedBitmapDrawable -> drawable.monochrome
            is MonochromeDrawableWrapper -> drawable.monochrome
            else -> null
        }

        @JvmStatic
        fun getMonochromeSource(drawable: Drawable?): Drawable? =
            (drawable as? MonochromeSourceDrawable)?.monochromeSource

        @JvmStatic
        fun withMonochrome(
            drawable: Drawable,
            monochrome: Drawable,
            isFromIconPack: Boolean,
        ): Drawable {
            if (drawable is ClockDrawableWrapper) {
                when (monochrome) {
                    is ClockDrawableWrapper -> drawable.overrideMonochromeSource(monochrome)
                    else -> drawable.overrideMonochromeDrawable(monochrome)
                }
                return drawable
            }
            val layer = (monochrome as? ClockDrawableWrapper)?.monochrome ?: monochrome

            return when (drawable) {
                is AdaptiveIconDrawable -> if (isFromIconPack) {
                    IconPackAdaptiveIconDrawable(
                        drawable.background,
                        drawable.foreground,
                        layer,
                    )
                } else {
                    CustomAdaptiveIconDrawable(
                        drawable.background,
                        drawable.foreground,
                        layer,
                    )
                }
                is ExtendedBitmapDrawable -> drawable.apply { this.monochrome = layer }
                else -> MonochromeDrawableWrapper(drawable, layer, isFromIconPack)
            }
        }

        @JvmStatic
        fun withMonochromeSource(
            drawable: Drawable,
            source: Drawable,
            isFromIconPack: Boolean,
        ): Drawable = when (drawable) {
            is ClockDrawableWrapper -> drawable.apply { monochromeSource = source }
            is AdaptiveIconDrawable -> if (isFromIconPack) {
                IconPackAdaptiveIconDrawable(
                    drawable.background,
                    drawable.foreground,
                ).apply {
                    monochromeSource = source
                }
            } else {
                CustomAdaptiveIconDrawable(
                    drawable.background,
                    drawable.foreground,
                ).apply {
                    monochromeSource = source
                }
            }
            is MonochromeSourceDrawable -> drawable.apply { monochromeSource = source }
            else -> MonochromeDrawableWrapper(drawable, null, isFromIconPack, source)
        }

        @JvmStatic
        val Drawable.isFromIconPack get() = (this as? IconPackDrawable)?.isFromIconPack ?: false
    }
}

class MonochromeDrawableWrapper(
    drawable: Drawable,
    val monochrome: Drawable?,
    override val isFromIconPack: Boolean,
    override var monochromeSource: Drawable? = null,
) : DrawableWrapper(drawable), IconPackDrawable, MonochromeSourceDrawable

class IconPackAdaptiveIconDrawable(
    background: Drawable?,
    foreground: Drawable?,
    monochrome: Drawable? = null,
    override val isFromIconPack: Boolean = true,
) : CustomAdaptiveIconDrawable(background, foreground, monochrome),
    IconPackDrawable,
    MonochromeSourceDrawable {
    override var monochromeSource: Drawable? = null
}
