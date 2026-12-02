package cn.ctgu.timetable

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow

internal data class GlassTabItem(val label: String, val icon: ImageVector)

/**
 * 液态玻璃底部导航：整条是玻璃胶囊，选中的标签下面还有一层会滑动的小玻璃「液滴」。
 * 玻璃要采样它背后的内容，调用方需把页面内容放进
 * `Modifier.layerBackdrop(backdrop)`，再把这条 bar 叠在上面。
 */
@Composable
internal fun LiquidGlassBottomBar(
    items: List<GlassTabItem>,
    selectedIndex: () -> Int,
    onSelect: (Int) -> Unit,
    backdrop: LayerBackdrop,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val palette = LocalAppPalette.current
    val capsule = RoundedCornerShape(percent = 50)
    val density = LocalDensity.current
    val lensPx = with(density) { 24.dp.toPx() }
    val blurPx = with(density) { 12.dp.toPx() }
    val dropletLensPx = with(density) { 14.dp.toPx() }
    val dropletBlurPx = with(density) { 4.dp.toPx() }
    val index by animateFloatAsState(
        targetValue = selectedIndex().toFloat(),
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 380f),
        label = "glassTabIndex",
    )

    BoxWithConstraints(
        modifier = modifier
            .height(64.dp)
            .shadow(16.dp, capsule, clip = false)
            .drawBackdrop(
                backdrop = backdrop,
                shape = { capsule },
                effects = {
                    vibrancy()
                    blur(blurPx)
                    lens(lensPx, lensPx)
                },
                highlight = { Highlight.Default },
                shadow = { Shadow() },
                innerShadow = { InnerShadow(radius = 6.dp, alpha = 0.35f) },
                onDrawSurface = {
                    // 没有模糊/折射能力的老设备上，也靠淡淡的染色和描边保持"玻璃"观感
                    drawRect(Color(0x1A2563EB))
                    drawRect(Color.White.copy(alpha = 0.30f))
                },
            )
            .border(1.dp, Color.White.copy(alpha = 0.55f), capsule)
            .padding(6.dp),
    ) {
        val tabWidth = maxWidth / items.size

        // 液滴：跟随选中项滑动的第二层玻璃
        Box(
            Modifier
                .offset(x = tabWidth * index)
                .width(tabWidth)
                .fillMaxHeight()
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { capsule },
                    effects = {
                        vibrancy()
                        blur(dropletBlurPx)
                        lens(dropletLensPx, dropletLensPx)
                    },
                    highlight = { Highlight.Default },
                    shadow = { Shadow() },
                    onDrawSurface = {
                        drawRect(Color(0x332563EB))
                        drawRect(Color.White.copy(alpha = 0.45f))
                    },
                ),
        )

        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            val selected = selectedIndex()
            items.forEachIndexed { i, item ->
                val isSelected = i == selected
                Column(
                    modifier = Modifier
                        .width(tabWidth)
                        .fillMaxHeight()
                        .clip(capsule)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { onSelect(i) },
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        item.icon,
                        contentDescription = item.label,
                        tint = if (isSelected) palette.accent else palette.textMuted,
                        modifier = Modifier.size(21.dp),
                    )
                    Text(
                        item.label,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        color = if (isSelected) palette.accent else palette.textMuted,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
