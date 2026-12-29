package com.velotrans.screentranslate.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velotrans.screentranslate.data.LanguageOption
import com.velotrans.screentranslate.data.SupportedLanguages
import com.velotrans.screentranslate.ui.theme.VeloColors
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Signature pill toggle modeled directly after the reference smart-home UI:
 * - ON: Vibrant orange track (#ED7326) with dark charcoal circular thumb + vertical bar "|"
 * - OFF: Soft gray track (#ECECEC) with crisp white circular thumb + hollow ring "O"
 */
@Composable
fun SmartPillToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    width: Dp = 84.dp,
    height: Dp = 44.dp
) {
    val thumbSize = height - 8.dp
    val trackColor by animateColorAsState(
        targetValue = when {
            !enabled -> Color(0xFFEAEAEA)
            checked -> VeloColors.AccentOrange
            else -> VeloColors.ToggleOffTrack
        },
        label = "toggleTrack"
    )
    val thumbColor by animateColorAsState(
        targetValue = when {
            !enabled -> Color(0xFFD2D2D2)
            checked -> VeloColors.Charcoal
            else -> Color.White
        },
        label = "toggleThumb"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) width - thumbSize - 4.dp else 4.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "toggleOffset"
    )

    Box(
        modifier = modifier
            .width(width)
            .height(height)
            .clip(CircleShape)
            .background(trackColor)
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onCheckedChange(!checked) },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(thumbSize)
                .shadow(elevation = if (checked) 2.dp else 3.dp, shape = CircleShape)
                .clip(CircleShape)
                .background(thumbColor),
            contentAlignment = Alignment.Center
        ) {
            if (checked) {
                // Crisp vertical white power bar "|"
                Box(
                    modifier = Modifier
                        .width(2.5.dp)
                        .height(12.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                )
            } else {
                // Crisp dark ring "O"
                Box(
                    modifier = Modifier
                        .size(11.dp)
                        .border(2.dp, VeloColors.Charcoal, CircleShape)
                )
            }
        }
    }
}

/**
 * Compact version of SmartPillToggle for list rows (e.g., per-app list).
 */
@Composable
fun CompactSmartToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    SmartPillToggle(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        width = 56.dp,
        height = 30.dp,
        modifier = modifier
    )
}

/**
 * 3-segment pill tab bar modeled after Cool | Dry | Fan in the reference screen.
 */
@Composable
fun SegmentedPillTabs(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        tabs.forEachIndexed { idx, title ->
            val selected = idx == selectedIndex
            val bg by animateColorAsState(
                targetValue = if (selected) VeloColors.Charcoal else VeloColors.CardLight,
                label = "segBg"
            )
            val fg by animateColorAsState(
                targetValue = if (selected) Color.White else VeloColors.TextSecondary,
                label = "segFg"
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(CircleShape)
                    .background(bg)
                    .clickable { onSelect(idx) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = title,
                    color = fg,
                    fontSize = 13.5.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Interactive Circular Dial modeled directly after the 24°C thermostat dial in the mockup!
 * Controls synchronized font scaling (80% - 120%) with draggable orange rim knob & live value readout.
 */
@Composable
fun CircularFontScaleDial(
    percent: Int,
    onPercentChange: (Int) -> Unit,
    subtitle: String = "Đồng bộ cỡ chữ",
    modifier: Modifier = Modifier
) {
    val minVal = 80
    val maxVal = 120
    val clamped = percent.coerceIn(minVal, maxVal)
    // Sweep across top arc from 180 deg (left, 80%) through 270 deg (top, 100%) to 360 deg (right, 120%)
    val fraction = (clamped - minVal).toFloat() / (maxVal - minVal).toFloat()
    val angleDeg = 180f + fraction * 180f

    fun updateFromOffset(offset: Offset, size: Size) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val dx = offset.x - cx
        val dy = offset.y - cy
        var deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
        if (deg < 0f) deg += 360f
        // Map top hemisphere [180..360] cleanly; clamp lower half to nearest end
        val mapped = when {
            deg in 180f..360f -> deg
            deg < 90f -> 360f
            else -> 180f
        }
        val f = ((mapped - 180f) / 180f).coerceIn(0f, 1f)
        val rawVal = (minVal + f * (maxVal - minVal)).roundToInt()
        val snapped = ((rawVal + 2) / 5) * 5 // Smooth 5% snap steps
        onPercentChange(snapped.coerceIn(minVal, maxVal))
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = "100%",
            color = VeloColors.TextSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
        Spacer(modifier = Modifier.height(4.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Text(
                text = "80%",
                color = VeloColors.TextSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(end = 12.dp)
            )

            Box(
                modifier = Modifier
                    .size(214.dp)
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            updateFromOffset(offset, Size(size.width.toFloat(), size.height.toFloat()))
                        }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            updateFromOffset(
                                change.position,
                                Size(size.width.toFloat(), size.height.toFloat())
                            )
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(214.dp)) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val outerArcRadius = size.minDimension * 0.485f
                    val ringRadius = size.minDimension * 0.405f
                    val innerFaceRadius = size.minDimension * 0.345f

                    // Subtle top directional guide arc (matching mockup)
                    drawArc(
                        color = Color(0xFFB9BDC4),
                        startAngle = 215f,
                        sweepAngle = 110f,
                        useCenter = false,
                        topLeft = Offset(center.x - outerArcRadius, center.y - outerArcRadius),
                        size = Size(outerArcRadius * 2, outerArcRadius * 2),
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                    )

                    // Outer soft metallic bevel ring
                    drawCircle(
                        brush = Brush.linearGradient(
                            colors = listOf(Color(0xFFD5DAE0), Color(0xFF9EA5AF))
                        ),
                        radius = ringRadius + 10.dp.toPx(),
                        center = center
                    )

                    // Inner ring track
                    drawCircle(
                        color = Color(0xFFB3B9C2),
                        radius = ringRadius + 3.dp.toPx(),
                        center = center
                    )

                    // Dark charcoal dial center face
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(Color(0xFF454545), Color(0xFF2F2F2F)),
                            center = Offset(center.x - 18f, center.y - 18f),
                            radius = innerFaceRadius * 1.4f
                        ),
                        radius = innerFaceRadius,
                        center = center
                    )

                    // Subtle inner highlight border
                    drawCircle(
                        color = Color.White.copy(alpha = 0.25f),
                        radius = innerFaceRadius,
                        center = center,
                        style = Stroke(width = 1.5.dp.toPx())
                    )

                    // Active orange progress arc along bezel
                    drawArc(
                        color = VeloColors.AccentOrange,
                        startAngle = 180f,
                        sweepAngle = (angleDeg - 180f).coerceAtLeast(2f),
                        useCenter = false,
                        topLeft = Offset(center.x - ringRadius, center.y - ringRadius),
                        size = Size(ringRadius * 2, ringRadius * 2),
                        style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round)
                    )

                    // Draggable orange dot indicator on rim
                    val rad = angleDeg * (PI / 180.0)
                    val knobX = center.x + (ringRadius * cos(rad)).toFloat()
                    val knobY = center.y + (ringRadius * sin(rad)).toFloat()
                    drawCircle(
                        color = Color.White,
                        radius = 7.dp.toPx(),
                        center = Offset(knobX, knobY)
                    )
                    drawCircle(
                        color = VeloColors.AccentOrange,
                        radius = 5.dp.toPx(),
                        center = Offset(knobX, knobY)
                    )
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "$clamped%",
                        color = Color.White,
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Light,
                        letterSpacing = (-1).sp
                    )
                    Text(
                        text = subtitle,
                        color = Color.White.copy(alpha = 0.65f),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Text(
                text = "120%",
                color = VeloColors.AccentOrange,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 12.dp)
            )
        }
    }
}

/**
 * Clean floating bottom bar modeled directly after the reference mockup:
 * active tab inside a dark charcoal pill with icon + text; inactive tabs as minimal icons.
 */
@Composable
fun VeloBottomNavBar(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val items = listOf(
        Triple(0, "Trang chủ", Icons.Rounded.Home),
        Triple(1, "Ứng dụng", Icons.Rounded.Apps),
        Triple(2, "Cài đặt", Icons.Rounded.Settings)
    )

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(VeloColors.CanvasWhite)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEach { (index, label, icon) ->
            val selected = selectedTab == index
            if (selected) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(VeloColors.Charcoal)
                        .clickable { onSelectTab(index) }
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = label,
                        color = Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .clickable { onSelectTab(index) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = label,
                        tint = VeloColors.Charcoal,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
    }
}

/**
 * Reusable light circular icon badge used inside cards (Air Conditioner / Lightning / TV style).
 */
@Composable
fun CardIconCircle(
    icon: ImageVector,
    tint: Color = VeloColors.Charcoal,
    bgColor: Color = Color.White,
    size: Dp = 46.dp
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(bgColor),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
    }
}

/**
 * Reusable searchable bottom sheet supporting 150+ Google Translate–equivalent languages
 * with quick All / Offline (59) / Popular filters and OFFLINE/ONLINE engine badges.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguagePickerBottomSheet(
    title: String,
    subtitle: String? = null,
    options: List<LanguageOption>,
    selectedCode: String?,
    showInheritGlobalOption: Boolean = false,
    inheritGlobalLabel: String = "Theo mặc định chung",
    onSelectCode: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var searchQuery by remember { mutableStateOf("") }
    var filterTab by remember { mutableIntStateOf(0) } // 0 = All, 1 = Offline (59), 2 = Popular

    val totalCount = remember(options) { options.count { it.code != SupportedLanguages.AUTO_CODE } }
    val offlineCount = remember(options) { options.count { it.supportsOffline } }

    val filteredOptions = remember(options, searchQuery, filterTab) {
        val base = when (filterTab) {
            1 -> SupportedLanguages.filterLanguages(options, searchQuery, onlyOffline = true)
            2 -> SupportedLanguages.filterLanguages(options, searchQuery, onlyOffline = false)
                .filter { it.code == SupportedLanguages.AUTO_CODE || it.isPopular }
            else -> SupportedLanguages.filterLanguages(options, searchQuery, onlyOffline = false)
        }
        base
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = VeloColors.CanvasWhite,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            Text(
                text = "$title ($totalCount)",
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                color = VeloColors.TextPrimary
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = subtitle,
                    fontSize = 12.sp,
                    color = VeloColors.TextSecondary
                )
            }
            Spacer(modifier = Modifier.height(12.dp))

            // Instant search across Vietnamese names, native names & ISO codes
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = {
                    Text(
                        text = "Tìm ngôn ngữ (VD: Khmer, Lào, Nhật, zh-TW...)",
                        fontSize = 13.sp,
                        color = VeloColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = VeloColors.TextSecondary,
                        modifier = Modifier.size(19.dp)
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Xóa",
                            tint = VeloColors.TextSecondary,
                            modifier = Modifier
                                .size(18.dp)
                                .clickable { searchQuery = "" }
                        )
                    }
                },
                singleLine = true,
                shape = CircleShape,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = VeloColors.CardLight,
                    unfocusedContainerColor = VeloColors.CardLight,
                    focusedBorderColor = VeloColors.Charcoal,
                    unfocusedBorderColor = Color.Transparent
                ),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Quick filter pills: All / Offline 59 / Popular
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val filterLabels = listOf(
                    "Tất cả ($totalCount)",
                    "Offline ($offlineCount)",
                    "Phổ biến"
                )
                filterLabels.forEachIndexed { idx, label ->
                    val active = filterTab == idx
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (active) VeloColors.Charcoal else VeloColors.CardLight)
                            .clickable { filterTab = idx }
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = label,
                            color = if (active) Color.White else VeloColors.TextSecondary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            LazyColumn(
                modifier = Modifier.height(380.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (showInheritGlobalOption && searchQuery.isBlank()) {
                    item {
                        val isSelected = selectedCode == null
                        LanguageRowItem(
                            primary = inheritGlobalLabel,
                            secondary = "Đồng bộ với ngôn ngữ chung của ứng dụng",
                            badge = "MẶC ĐỊNH",
                            modeTag = null,
                            isOfflineTag = false,
                            selected = isSelected,
                            onClick = {
                                onSelectCode(null)
                                onDismiss()
                            }
                        )
                    }
                }
                if (filteredOptions.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 36.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Không tìm thấy ngôn ngữ phù hợp",
                                color = VeloColors.TextSecondary,
                                fontSize = 13.5.sp
                            )
                        }
                    }
                } else {
                    items(filteredOptions, key = { it.code }) { option ->
                        val isSelected = option.code == selectedCode
                        val modeTag = when {
                            option.code == SupportedLanguages.AUTO_CODE -> "AI"
                            option.supportsOffline -> "OFFLINE"
                            else -> "ONLINE"
                        }
                        LanguageRowItem(
                            primary = option.displayName,
                            secondary = option.nativeName,
                            badge = option.shortCode,
                            modeTag = modeTag,
                            isOfflineTag = option.supportsOffline || option.code == SupportedLanguages.AUTO_CODE,
                            selected = isSelected,
                            onClick = {
                                onSelectCode(option.code)
                                onDismiss()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LanguageRowItem(
    primary: String,
    secondary: String,
    badge: String,
    modeTag: String?,
    isOfflineTag: Boolean,
    selected: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(if (selected) VeloColors.Charcoal else VeloColors.CardLight)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(if (selected) VeloColors.AccentOrange else Color.White)
                .padding(horizontal = 8.dp, vertical = 5.dp)
        ) {
            Text(
                text = badge,
                color = if (selected) Color.White else VeloColors.Charcoal,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = primary,
                color = if (selected) Color.White else VeloColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = secondary,
                color = if (selected) Color.White.copy(alpha = 0.7f) else VeloColors.TextSecondary,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (modeTag != null && !selected) {
            Spacer(modifier = Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isOfflineTag) VeloColors.SuccessBg else VeloColors.AccentOrangeSoft)
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            ) {
                Text(
                    text = modeTag,
                    color = if (isOfflineTag) VeloColors.SuccessGreen else VeloColors.AccentOrange,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        if (selected) {
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = VeloColors.AccentOrange,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}
