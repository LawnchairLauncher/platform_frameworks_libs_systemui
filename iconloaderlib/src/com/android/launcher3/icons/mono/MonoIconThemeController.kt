/*
 * Copyright (C) 2024 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.launcher3.icons.mono

import android.annotation.TargetApi
import android.app.ActivityThread
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Bitmap.Config.ALPHA_8
import android.graphics.Bitmap.Config.ARGB_8888
import android.graphics.Bitmap.Config.HARDWARE
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.util.Log
import app.lawnchair.icons.CustomAdaptiveIconDrawable
import app.lawnchair.icons.shouldForceMonochrome
import com.android.launcher3.Flags
import com.android.launcher3.icons.BaseIconFactory
import com.android.launcher3.icons.BaseIconFactory.MODE_ALPHA
import com.android.launcher3.icons.BitmapInfo
import com.android.launcher3.icons.IconNormalizer.ICON_VISIBLE_AREA_FACTOR
import com.android.launcher3.icons.IconProvider
import com.android.launcher3.icons.IconThemeController
import com.android.launcher3.icons.MonochromeIconFactory
import com.android.launcher3.icons.SourceHint
import com.android.launcher3.icons.ThemedBitmap
import java.nio.ByteBuffer

import androidx.core.graphics.BlendModeColorFilterCompat
import androidx.core.graphics.BlendModeCompat

@TargetApi(Build.VERSION_CODES.TIRAMISU)
class MonoIconThemeController(
    private val shouldForceThemeIcon: Boolean = false,
    private val colorProvider: (Context) -> IntArray = ThemedIconDrawable.Companion::getColors,
) : IconThemeController {

    override val themeID = "with-theme"

    override fun createThemedBitmap(
        icon: AdaptiveIconDrawable,
        info: BitmapInfo,
        factory: BaseIconFactory,
        sourceHint: SourceHint?,
    ): ThemedBitmap? {
        val shapePath = factory.getShapePath(icon, Rect(0, 0, info.icon.width, info.icon.height))
        val mono =
            getMonochromeDrawable(
                icon,
                info,
                shapePath,
                sourceHint?.isFileDrawable ?: false,
                shouldForceThemeIcon,
            ) ?: return null
        return MonoThemedBitmap(
            factory.createIconBitmap(mono, ICON_VISIBLE_AREA_FACTOR, MODE_ALPHA),
            factory.whiteShadowLayer,
            colorProvider,
        )
    }

    // LC-Note: render mono with shape path
    override fun createThemedBitmap(
        monochrome: Drawable,
        shapePath: Path,
        info: BitmapInfo,
        factory: BaseIconFactory,
        sourceHint: SourceHint?,
    ): ThemedBitmap = MonoThemedBitmap(
        factory.createIconBitmap(
            ClippedMonoDrawable(monochrome, shapePath),
            ICON_VISIBLE_AREA_FACTOR,
            MODE_ALPHA,
        ),
        factory.whiteShadowLayer,
        colorProvider,
    )

    /**
     * Returns a monochromatic version of the given drawable or null, if it is not supported
     *
     * @param base the original icon
     */
    private fun getMonochromeDrawable(
        base: AdaptiveIconDrawable,
        info: BitmapInfo,
        shapePath: Path,
        isFileDrawable: Boolean,
        shouldForceThemeIcon: Boolean,
    ): Drawable? {
        val mono = (base as? CustomAdaptiveIconDrawable)?.monochrome
            ?: if (IconProvider.ATLEAST_T) base.monochrome else null
        if (mono != null) {
            return ClippedMonoDrawable(mono, shapePath)
        }
        if (ActivityThread.currentApplication().applicationContext.shouldForceMonochrome() && shouldForceThemeIcon && !isFileDrawable) {
            return MonochromeIconFactory(info.icon.width).wrap(base, shapePath)
        }
        return null
    }

    override fun decode(
        data: ByteArray,
        info: BitmapInfo,
        factory: BaseIconFactory,
        sourceHint: SourceHint,
    ): ThemedBitmap {
        val icon = info.icon
        if (data.size != icon.height * icon.width) return ThemedBitmap.NOT_SUPPORTED

        var monoBitmap = Bitmap.createBitmap(icon.width, icon.height, ALPHA_8)
        monoBitmap.copyPixelsFromBuffer(ByteBuffer.wrap(data))

        val hwMonoBitmap = monoBitmap.copy(HARDWARE, false /*isMutable*/)
        if (hwMonoBitmap != null) {
            monoBitmap.recycle()
            monoBitmap = hwMonoBitmap
        }
        return MonoThemedBitmap(monoBitmap, factory.whiteShadowLayer, colorProvider)
    }

    override fun createThemedAdaptiveIcon(
        context: Context,
        originalIcon: AdaptiveIconDrawable,
        info: BitmapInfo?,
    ): AdaptiveIconDrawable {
        val colors = colorProvider(context)
        originalIcon.mutate()
        // LC-Note: support API 32 and below
        var monoDrawable = (CustomAdaptiveIconDrawable.wrapNonNull(originalIcon) as? CustomAdaptiveIconDrawable)
            ?.monochrome?.apply { setTint(colors[1]) }

        if (monoDrawable == null) {
            info?.themedBitmap?.let { themedBitmap ->
                if (themedBitmap is MonoThemedBitmap) {
                    val bitmap = themedBitmap.mono
                    val drawableBitmap =
                        if (bitmap.config == HARDWARE) {
                            // LC-Note: AdaptiveIconDrawable rasterise layers on a software canvas
                            // Memory usage should be negatable enough
                            bitmap.copy(ARGB_8888, false) ?: run {
                                Log.w("LC-MonoIconThemeController", "Unable to copy themed icon to software bitmap")
                                return originalIcon
                            }
                        } else {
                            bitmap
                        }
                    // Inject a previously generated monochrome icon
                    // Use BitmapDrawable instead of FastBitmapDrawable so that the colorState is
                    // preserved in constantState
                    // Inset the drawable according to the AdaptiveIconDrawable layers
                    monoDrawable =
                        InsetDrawable(
                            BitmapDrawable(drawableBitmap).apply {
                                colorFilter = BlendModeColorFilterCompat.createBlendModeColorFilterCompat(
                                    colors[1],
                                    BlendModeCompat.SRC_IN,
                                )
                            },
                            AdaptiveIconDrawable.getExtraInsetFraction() / 2,
                        )
                }
            }
        }

        return monoDrawable?.let { AdaptiveIconDrawable(ColorDrawable(colors[0]), it) }
            ?: originalIcon
    }

    class ClippedMonoDrawable(base: Drawable?, private val shapePath: Path) :
        InsetDrawable(base, -AdaptiveIconDrawable.getExtraInsetFraction()) {
        // TODO(b/399666950): remove this after launcher icon shapes is fully enabled
        private val mCrop = AdaptiveIconDrawable(ColorDrawable(Color.BLACK), null)

        override fun draw(canvas: Canvas) {
            mCrop.bounds = bounds
            val saveCount = canvas.save()
            if (Flags.enableLauncherIconShapes()) {
                canvas.clipPath(shapePath)
            } else {
                canvas.clipPath(mCrop.iconMask)
            }
            super.draw(canvas)
            canvas.restoreToCount(saveCount)
        }
    }
}
