package cn.ctgu.timetable.liquid

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import cn.ctgu.timetable.AppPalette
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import androidx.compose.foundation.clickable

/**
 * 玻璃光学与弹簧参数，按 bilalgursen/liquid-glass（MIT）的材质/物理规范
 * 映射到底层 kyant0:backdrop 引擎：
 * - `PRESS = { omega: 16, zeta: 0.6 }` -> `spring(dampingRatio = 0.6f, stiffness = 420f)`
 * - `GlassCard`：3dp 轻磨砂 + 1.5x 饱和度（vibrancy）+ 边缘折射 + 85% 浅色 / 62% 深色底染 + 双层柔阴影
 * - `GlassButton`：clear / tinted 两种材质，按压微胀 + 高光边缘渐强
 */
internal object LiquidGlassTokens {
    val PressSpring = spring<Float>(dampingRatio = 0.6f, stiffness = 420f)
    val CardShape = RoundedCornerShape(26.dp)
    val ToolbarShape = RoundedCornerShape(18.dp)
    val DialogShape = RoundedCornerShape(26.dp)
    val PillButtonShape = CapsuleShape
}

/**
 * 为清透玻璃提供可折射的柔和色晕背景（对应 bilalgursen/liquid-glass layout.md：
 * "Give clear glass something to bend"）。单次 `drawBehind` 完成绘制，不增加布局节点。
 */
internal fun Modifier.editorialGlassAura(palette: AppPalette): Modifier = drawBehind {
    drawRect(palette.bgPage)
    val maxDim = maxOf(size.width, size.height).coerceAtLeast(1f)
    val warmAlpha = if (palette.isDark) 0.14f else 0.12f
    val coolAlpha = if (palette.isDark) 0.10f else 0.08f
    drawRect(
        Brush.radialGradient(
            colors = listOf(palette.accent.copy(alpha = warmAlpha), Color.Transparent),
            center = Offset(size.width * 0.85f, size.height * 0.18f),
            radius = maxDim * 0.72f,
        )
    )
    drawRect(
        Brush.radialGradient(
            colors = listOf(
                (if (palette.isDark) Color(0xFF475569) else Color(0xFFD6C7B2)).copy(alpha = coolAlpha),
                Color.Transparent,
            ),
            center = Offset(size.width * 0.15f, size.height * 0.84f),
            radius = maxDim * 0.68f,
        )
    )
}

/**
 * 对应 bilalgursen/liquid-glass `GlassCard`：
 * 保持主体轻磨砂可读（85% 纸白 / 62% 深灰），边缘折射背后内容并带细腻高光与柔阴影。
 */
internal fun Modifier.liquidGlassCard(
    backdrop: Backdrop,
    palette: AppPalette,
    shape: Shape = LiquidGlassTokens.CardShape,
    blurDp: Dp = 6.dp,
): Modifier = drawBackdrop(
    backdrop = backdrop,
    shape = { shape },
    effects = {
        vibrancy()
        blur(blurDp.toPx())
        lens(18f.dp.toPx(), 18f.dp.toPx())
    },
    highlight = {
        Highlight.Default.copy(alpha = if (palette.isDark) 0.45f else 0.36f)
    },
    shadow = {
        Shadow(
            radius = 24.dp,
            alpha = if (palette.isDark) 0.24f else 0.08f,
        )
    },
    innerShadow = {
        InnerShadow(
            radius = 4.dp,
            alpha = if (palette.isDark) 0.08f else 0.04f,
        )
    },
    onDrawSurface = {
        val tint = if (palette.isDark) {
            Color(0xFF282828).copy(alpha = 0.62f)
        } else {
            palette.bgSurface.copy(alpha = 0.85f)
        }
        drawRect(tint)
    },
)

/**
 * 悬浮玻璃工具条（例如拖动调课时的悬浮条）：透出下方彩色课程块并沿边缘产生折射。
 */
internal fun Modifier.liquidGlassToolbar(
    backdrop: Backdrop,
    palette: AppPalette,
    shape: Shape = LiquidGlassTokens.ToolbarShape,
): Modifier = drawBackdrop(
    backdrop = backdrop,
    shape = { shape },
    effects = {
        vibrancy()
        blur(10f.dp.toPx())
        lens(16f.dp.toPx(), 18f.dp.toPx(), chromaticAberration = true)
    },
    highlight = {
        Highlight.Default.copy(alpha = if (palette.isDark) 0.48f else 0.44f)
    },
    shadow = {
        Shadow(
            radius = 18.dp,
            alpha = if (palette.isDark) 0.26f else 0.12f,
        )
    },
    innerShadow = {
        InnerShadow(
            radius = 6.dp,
            alpha = 0.07f,
        )
    },
    onDrawSurface = {
        drawRect(
            if (palette.isDark) Color(0xFF24221E).copy(alpha = 0.62f)
            else palette.bgSurface.copy(alpha = 0.72f)
        )
    },
)

enum class GlassButtonMaterial {
    Clear,
    Tinted,
}

/**
 * 对应 bilalgursen/liquid-glass `GlassButton`：
 * 按压时按 `PRESS (zeta=0.6)` 弹簧微胀，镜面高光与折射随之增强。
 */
@Composable
internal fun GlassPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    material: GlassButtonMaterial = GlassButtonMaterial.Tinted,
    backdrop: Backdrop? = null,
    tintColor: Color = Color(0xFFCC785C),
    contentColor: Color = Color.White,
    isLightTheme: Boolean = true,
    shape: Shape = LiquidGlassTokens.PillButtonShape,
    contentPadding: PaddingValues = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val pressProgress by animateFloatAsState(
        targetValue = if (pressed && enabled) 1f else 0f,
        animationSpec = LiquidGlassTokens.PressSpring,
        label = "glassButtonPress",
    )

    val glassModifier = if (backdrop != null) {
        Modifier.drawBackdrop(
            backdrop = backdrop,
            shape = { shape },
            effects = {
                vibrancy()
                blur(lerp(8f, 3f, pressProgress).dp.toPx())
                lens(
                    lerp(14f, 20f, pressProgress).dp.toPx(),
                    lerp(14f, 22f, pressProgress).dp.toPx(),
                    chromaticAberration = material == GlassButtonMaterial.Clear,
                )
            },
            highlight = {
                Highlight.Default.copy(
                    alpha = lerp(
                        if (material == GlassButtonMaterial.Tinted) 0.34f else 0.40f,
                        0.85f,
                        pressProgress,
                    )
                )
            },
            shadow = {
                Shadow(
                    radius = lerp(12f, 18f, pressProgress).dp,
                    alpha = lerp(0.10f, 0.18f, pressProgress),
                )
            },
            innerShadow = {
                InnerShadow(
                    radius = 5.dp,
                    alpha = lerp(0.06f, 0.12f, pressProgress),
                )
            },
            layerBlock = {
                val scale = lerp(1f, 1.022f, pressProgress)
                scaleX = scale
                scaleY = scale
            },
            onDrawSurface = {
                val baseAlpha = when (material) {
                    GlassButtonMaterial.Tinted -> if (enabled) 0.88f else 0.45f
                    GlassButtonMaterial.Clear -> if (isLightTheme) 0.60f else 0.20f
                }
                val color = when (material) {
                    GlassButtonMaterial.Tinted -> tintColor
                    GlassButtonMaterial.Clear -> if (isLightTheme) Color.White else Color.White
                }
                drawRect(color.copy(alpha = baseAlpha))
            },
        )
    } else {
        Modifier.graphicsLayer {
            val scale = lerp(1f, 1.022f, pressProgress)
            scaleX = scale
            scaleY = scale
        }
    }

    val containerModifier = if (backdrop != null) {
        modifier
            .then(glassModifier)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
    } else {
        modifier.then(glassModifier)
    }

    if (backdrop != null) {
        Box(
            modifier = containerModifier.defaultMinSize(minHeight = 46.dp),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(LocalContentColor provides contentColor) {
                Row(
                    Modifier.padding(contentPadding),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                    content = content,
                )
            }
        }
    } else {
        Surface(
            onClick = onClick,
            enabled = enabled,
            interactionSource = interactionSource,
            shape = shape,
            color = when (material) {
                GlassButtonMaterial.Tinted -> tintColor.copy(alpha = if (enabled) 0.94f else 0.45f)
                GlassButtonMaterial.Clear -> (if (isLightTheme) Color.White else Color.White).copy(alpha = if (isLightTheme) 0.72f else 0.14f)
            },
            contentColor = contentColor,
            border = BorderStroke(
                width = 0.8.dp,
                color = Color.White.copy(alpha = if (material == GlassButtonMaterial.Tinted) 0.28f else 0.45f),
            ),
            shadowElevation = if (enabled) 4.dp else 0.dp,
            modifier = containerModifier.defaultMinSize(minHeight = 46.dp),
        ) {
            Row(
                Modifier.padding(contentPadding),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}

/**
 * 对应 bilalgursen/liquid-glass `GlassDialog` 容器样式：
 * 高圆角（26dp）+ 柔和描边高光 + 纸/墨半透表面。
 */
@Composable
internal fun GlassDialogSurface(
    palette: AppPalette,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Surface(
        shape = LiquidGlassTokens.DialogShape,
        color = if (palette.isDark) Color(0xFF23211D).copy(alpha = 0.94f) else palette.bgSurface.copy(alpha = 0.96f),
        border = BorderStroke(
            0.9.dp,
            if (palette.isDark) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.85f),
        ),
        shadowElevation = 18.dp,
        modifier = modifier,
    ) {
        Box(content = content)
    }
}
