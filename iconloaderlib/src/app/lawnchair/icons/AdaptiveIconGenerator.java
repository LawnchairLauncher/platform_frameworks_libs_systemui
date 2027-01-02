/*
 *     This file is part of Lawnchair Launcher.
 *
 *     Lawnchair Launcher is free software: you can redistribute it and/or modify
 *     it under the terms of the GNU General Public License as published by
 *     the Free Software Foundation, either version 3 of the License, or
 *     (at your option) any later version.
 *
 *     Lawnchair Launcher is distributed in the hope that it will be useful,
 *     but WITHOUT ANY WARRANTY; without even the implied warranty of
 *     MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 *     GNU General Public License for more details.
 *
 *     You should have received a copy of the GNU General Public License
 *     along with Lawnchair Launcher.  If not, see <https://www.gnu.org/licenses/>.
 */

package app.lawnchair.icons;

import static java.lang.Math.max;
import static java.lang.Math.min;
import static java.lang.Math.round;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.RectF;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.util.Log;
import android.util.SparseIntArray;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

import com.android.launcher3.icons.IconNormalizer;

/**
 * Ported from Lawndesk's {@code ch.deletescape.lawnchair.adaptive.AdaptiveIconGenerator}
 * (GPLv3, https://github.com/j67678/Lawndesk) and adapted to Lawnchair 16 APIs.
 *
 * Generates an adaptive icon for legacy (non-adaptive) icons: extracts a suitable
 * background color and scales the foreground so its visible content fills the icon mask.
 */
public class AdaptiveIconGenerator {

    private static final String TAG = "AdaptiveIconGenerator";

    // Average number of derived colors (based on averages with ~100 icons and performance testing)
    private static final int NUMBER_OF_COLORS_GUESSTIMATION = 45;

    // Found after some experimenting, might be improved with some more testing
    private static final float FULL_BLEED_ICON_SCALE = 1.44f;
    // Found after some experimenting, might be improved with some more testing
    private static final float NO_MIXIN_ICON_SCALE = 1.40f;
    // Icons with less than 5 colors are considered as "single color"
    private static final int SINGLE_COLOR_LIMIT = 5;
    // Minimal alpha to be considered opaque
    private static final int MIN_VISIBLE_ALPHA = 0xEF;

    private final Context context;
    private final int iconBitmapSize;
    private final Drawable icon;

    private final boolean extractColor;
    private final boolean treatWhite;

    private boolean ranLoop;
    private boolean shouldWrap;
    private int backgroundColor = Color.WHITE;
    private boolean isFullBleed;
    private boolean noMixinNeeded;
    private boolean fullBleedChecked;
    private boolean matchesMaskShape;
    private boolean isBackgroundWhite;
    private float scale;
    private int height;
    private float aHeight;
    private int width;
    private float aWidth;
    private Drawable result;

    private CustomAdaptiveIconDrawable tmp;

    public AdaptiveIconGenerator(Context context, @NonNull Drawable icon, int iconBitmapSize) {
        this.context = context;
        this.iconBitmapSize = iconBitmapSize;
        Drawable wrapped = CustomAdaptiveIconDrawable.wrap(icon);
        this.icon = wrapped != null ? wrapped : icon;
        this.shouldWrap = IconPreferencesKt.shouldAutoAdaptiveCrop(context);
        this.extractColor = shouldWrap;
        // White-only adaptive icon treatment is currently not exposed as a preference;
        // keep the generator capable of handling it for future use.
        this.treatWhite = false;
    }

    private void loop() {
        if (!shouldWrap) {
            onExitLoop();
            return;
        }

        Drawable extractee = icon;
        if (icon instanceof AdaptiveIconDrawable) {
            if (!treatWhite) {
                onExitLoop();
                return;
            }
            AdaptiveIconDrawable aid = (AdaptiveIconDrawable) icon;
            if (!isWhiteOnlyBackground(aid.getBackground())) {
                onExitLoop();
                return;
            }
            isBackgroundWhite = true;
            extractee = aid.getForeground();
        }

        if (extractee == null) {
            Log.e(TAG, "extractee is null, skipping.");
            onExitLoop();
            return;
        }

        IconNormalizer normalizer = new IconNormalizer(context, iconBitmapSize);
        boolean[] outShape = new boolean[1];
        RectF bounds = new RectF();

        initTmpIfNeeded();
        scale = normalizer.getScale(extractee, bounds, tmp.getIconMask(), outShape,
                MIN_VISIBLE_ALPHA);
        matchesMaskShape = outShape[0];

        if (extractee instanceof ColorDrawable) {
            isFullBleed = true;
            fullBleedChecked = true;
        }

        final Bitmap bitmap = IconPreferencesKt.drawableToBitmap(extractee);
        if (bitmap == null) {
            onExitLoop();
            return;
        }

        width = bitmap.getWidth();
        height = bitmap.getHeight();
        if (width <= 0 || height <= 0) {
            onExitLoop();
            return;
        }

        aWidth = width * (1 - (bounds.left + bounds.right));
        aHeight = height * (1 - (bounds.top + bounds.bottom));

        // Check if the icon is squareish
        final float ratio = aWidth > 0 ? aHeight / aWidth : 0f;
        boolean isSquareish = 0.999 < ratio && ratio < 1.0001;
        boolean almostSquarish = isSquareish || (0.97 < ratio && ratio < 1.005);
        if (!isSquareish) {
            isFullBleed = false;
            fullBleedChecked = true;
        }

        if (!bitmap.hasAlpha()) {
            isFullBleed = true;
            fullBleedChecked = true;
        }

        final int size = width * height;
        SparseIntArray rgbScoreHistogram = new SparseIntArray(NUMBER_OF_COLORS_GUESSTIMATION);
        final int[] pixels = new int[size];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);

        /*
         *   Calculate the number of padding pixels around the actual icon (i)
         *   +----------------+
         *   |      top       |
         *   +---+--------+---+
         *   |   |        |   |
         *   | l |    i   | r |
         *   |   |        |   |
         *   +---+--------+---+
         *   |     bottom     |
         *   +----------------+
         */
        float visibleHeight = height * (1 - bounds.top - bounds.bottom);
        float l = bounds.left * width * visibleHeight;
        float top = bounds.top * height * width;
        float r = bounds.right * width * visibleHeight;
        float bottom = bounds.bottom * height * width;
        int addPixels = Math.round(l + top + r + bottom);

        // Any icon with less than 10% transparent pixels (padding excluded) is considered
        // "full-bleed-ish"
        final int maxTransparent = (int) (round(size * .10) + addPixels);
        // Any icon with less than 27% transparent pixels (padding excluded) doesn't need a
        // color mix-in
        final int noMixinScore = (int) (round(size * .27) + addPixels);

        int highScore = 0;
        int bestRGB = 0;
        int transparentScore = 0;
        for (int pixel : pixels) {
            int alpha = 0xFF & (pixel >> 24);
            if (alpha < MIN_VISIBLE_ALPHA) {
                // Drop mostly-transparent pixels.
                transparentScore++;
                if (transparentScore > maxTransparent) {
                    isFullBleed = false;
                    fullBleedChecked = true;
                    if (!extractColor) {
                        break;
                    }
                }
                continue;
            }
            // Reduce color complexity.
            int rgb = posterize(pixel);
            if (rgb < 0) {
                // Defensively avoid array bounds violations.
                continue;
            }
            int currentScore = rgbScoreHistogram.get(rgb) + 1;
            rgbScoreHistogram.append(rgb, currentScore);
            if (currentScore > highScore) {
                highScore = currentScore;
                bestRGB = rgb;
            }
        }

        // add back the alpha channel
        bestRGB |= 0xff << 24;

        // not yet checked = not set to false = has to be full bleed,
        // isBackgroundWhite = true = is adaptive
        isFullBleed |= !fullBleedChecked && !isBackgroundWhite;

        // return early if a mix-in isnt needed
        noMixinNeeded = !isFullBleed && !isBackgroundWhite && almostSquarish
                && transparentScore <= noMixinScore;
        if (isFullBleed || noMixinNeeded) {
            backgroundColor = bestRGB;
            onExitLoop();
            return;
        }

        if (!extractColor) {
            backgroundColor = Color.WHITE;
            onExitLoop();
            return;
        }

        // "single color"
        final int numColors = rgbScoreHistogram.size();
        boolean singleColor = numColors <= SINGLE_COLOR_LIMIT;

        // Convert to HSL to get the lightness and adjust the color
        final float[] hsl = new float[3];
        ColorUtils.colorToHSL(bestRGB, hsl);
        float lightness = hsl[2];

        boolean light = lightness > .5;
        // Apply dark background to mostly white icons
        boolean veryLight = lightness > .75 && singleColor;
        // Apply light background to mostly dark icons
        boolean veryDark = lightness < .35 && singleColor;

        // Adjust color to reach suitable contrast depending on the relationship between the colors
        final int opaqueSize = size - transparentScore;
        final float pxPerColor = opaqueSize / (float) numColors;
        float mixRatio = min(max(pxPerColor / highScore, .15f), .7f);

        // Vary color mix-in based on lightness and amount of colors
        int fill = (light && !veryLight) || veryDark ? 0xFFFFFFFF : 0xFF333333;
        backgroundColor = ColorUtils.blendARGB(bestRGB, fill, mixRatio);
        onExitLoop();
    }

    private void onExitLoop() {
        ranLoop = true;
        result = genResult();
    }

    private Drawable genResult() {
        if (!shouldWrap) {
            return icon;
        }
        if (icon instanceof AdaptiveIconDrawable) {
            if (!treatWhite || !isBackgroundWhite) {
                return icon;
            }
            AdaptiveIconDrawable aid = (AdaptiveIconDrawable) icon;
            if (aid.getBackground() instanceof ColorDrawable) {
                Drawable mutated = aid.mutate();
                if (mutated instanceof AdaptiveIconDrawable mutIcon
                        && mutIcon.getBackground() instanceof ColorDrawable) {
                    ((ColorDrawable) mutIcon.getBackground()).setColor(backgroundColor);
                    return mutIcon;
                }
            }
            return new CustomAdaptiveIconDrawable(
                    new ColorDrawable(backgroundColor), aid.getForeground());
        }
        initTmpIfNeeded();
        FixedScaleDrawable foreground = (FixedScaleDrawable) tmp.getForeground();
        foreground.setDrawable(icon);
        if (matchesMaskShape || isFullBleed || noMixinNeeded) {
            float resultScale;
            if (noMixinNeeded) {
                float upScale = min(width / aWidth, height / aHeight);
                resultScale = NO_MIXIN_ICON_SCALE * upScale;
            } else {
                float upScale = max(width / aWidth, height / aHeight);
                resultScale = FULL_BLEED_ICON_SCALE * upScale;
            }
            foreground.setScale(resultScale);
        } else {
            foreground.setScale(scale);
        }
        ((ColorDrawable) tmp.getBackground()).setColor(backgroundColor);
        return tmp;
    }

    private void initTmpIfNeeded() {
        if (tmp == null) {
            tmp = new CustomAdaptiveIconDrawable(
                    new ColorDrawable(Color.WHITE), new FixedScaleDrawable());
            tmp.setBounds(0, 0, 1, 1);
        }
    }

    public Drawable getResult() {
        if (!ranLoop) {
            loop();
        }
        return result;
    }

    private static int posterize(int color) {
        // Quantize each RGB channel to 16 levels, preserving channel positions and dropping alpha.
        return color & 0xF0F0F0;
    }

    private static boolean isWhiteOnlyBackground(Drawable background) {
        if (background == null) {
            return false;
        }
        if (background instanceof ColorDrawable) {
            return ((ColorDrawable) background).getColor() == Color.WHITE;
        }
        Bitmap bitmap = IconPreferencesKt.drawableToBitmap(background);
        if (bitmap == null) {
            return false;
        }
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        int[] pixels = new int[w * h];
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
        for (int pixel : pixels) {
            int alpha = 0xFF & (pixel >> 24);
            if (alpha >= MIN_VISIBLE_ALPHA && (pixel & 0x00FFFFFF) != 0x00FFFFFF) {
                return false;
            }
        }
        return true;
    }
}
