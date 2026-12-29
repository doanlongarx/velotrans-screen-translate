package com.velotrans.screentranslate.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.SyncAlt
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velotrans.screentranslate.data.EngineStatus
import com.velotrans.screentranslate.data.GlobalSettings
import com.velotrans.screentranslate.data.RuntimeTranslationState
import com.velotrans.screentranslate.data.SupportedLanguages
import com.velotrans.screentranslate.ui.components.CardIconCircle
import com.velotrans.screentranslate.ui.components.CompactSmartToggle
import com.velotrans.screentranslate.ui.components.LanguagePickerBottomSheet
import com.velotrans.screentranslate.ui.components.SmartPillToggle
import com.velotrans.screentranslate.ui.theme.VeloColors
import com.velotrans.screentranslate.updater.UpdateUiState

@Composable
fun HomeDashboardScreen(
    settings: GlobalSettings,
    runtime: RuntimeTranslationState,
    isAccessibilityGranted: Boolean,
    isNotificationGranted: Boolean,
    isOverlayGranted: Boolean,
    updateState: UpdateUiState,
    onOpenUpdateSheet: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onToggleMaster: (Boolean) -> Unit,
    onToggleBidirectional: (Boolean) -> Unit,
    onTogglePreserveTech: (Boolean) -> Unit,
    onToggleSkipAppSettings: (Boolean) -> Unit,
    onSelectSourceLang: (String) -> Unit,
    onSelectTargetLang: (String) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRequestColorSampler: () -> Unit,
    onOpenSettingsTab: () -> Unit,
    onOpenAppsTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showSourcePicker by remember { mutableStateOf(false) }
    var showTargetPicker by remember { mutableStateOf(false) }

    val sourceOpt = SupportedLanguages.findByCode(settings.sourceLanguage)
    val targetOpt = SupportedLanguages.findTargetByCode(settings.targetLanguage)
    val arrow = if (settings.bidirectionalEnabled || runtime.effectiveBidirectional) "↔" else "→"
    val enabledAppsCount = settings.appConfigs.values.count { it.enabled }

    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(VeloColors.CanvasWhite)
            .verticalScroll(scrollState)
            .padding(horizontal = 20.dp)
            .padding(top = 14.dp, bottom = 20.dp)
    ) {
        // 1. Top Bar: Circular Emblem (left) + Charcoal Pill Output Language Selector (right)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(VeloColors.CardLight)
                    .border(1.5.dp, VeloColors.Charcoal, CircleShape)
                    .clickable { onOpenSettingsTab() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Translate,
                    contentDescription = "VeloTrans",
                    tint = VeloColors.Charcoal,
                    modifier = Modifier.size(24.dp)
                )
            }

            // Top-right dark pill selector (modeled after "Home v" pill)
            Row(
                modifier = Modifier
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(VeloColors.Charcoal)
                    .clickable { showTargetPicker = true }
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = targetOpt.displayName,
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(22.dp))

        // 2. Greeting / Live Status Header (modeled after "Good morning! / 32°C")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when {
                        runtime.status == EngineStatus.BLOCKED_SECURITY_APP -> "Đã bảo vệ!"
                        settings.masterEnabled && isAccessibilityGranted -> "Sẵn sàng dịch!"
                        !isAccessibilityGranted -> "VeloTrans"
                        else -> "Đang tạm tắt"
                    },
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = VeloColors.TextPrimary,
                    letterSpacing = (-0.5).sp
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${SupportedLanguages.TARGET_LANGUAGES.size} ngôn ngữ · ${SupportedLanguages.OFFLINE_LANGUAGES.size} gói offline",
                    fontSize = 12.5.sp,
                    color = VeloColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Column(horizontalAlignment = Alignment.End) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = if (runtime.lastLatencyMs > 0) "${runtime.lastLatencyMs}ms" else "LIVE",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = VeloColors.TextPrimary
                    )
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = null,
                        tint = VeloColors.AccentOrange,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Text(
                    text = "$enabledAppsCount App · Bảo mật ON",
                    fontSize = 11.sp,
                    color = VeloColors.TextSecondary
                )
            }
        }

        // Compact Update Banner when a newer GitHub release is available
        if (updateState is UpdateUiState.UpdateAvailable || updateState is UpdateUiState.ReadyToInstall) {
            val newVersion = when (updateState) {
                is UpdateUiState.UpdateAvailable -> updateState.release.versionName
                is UpdateUiState.ReadyToInstall -> updateState.release.versionName
                else -> ""
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(VeloColors.Charcoal)
                    .clickable { onOpenUpdateSheet() }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.SystemUpdate,
                    contentDescription = null,
                    tint = VeloColors.AccentOrange,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Có bản cập nhật mới v$newVersion",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                    Text(
                        text = "Chạm để tải & cài đặt trực tiếp trong ứng dụng",
                        fontSize = 11.sp,
                        color = Color.White.copy(alpha = 0.72f)
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(VeloColors.AccentOrange)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "Cập nhật",
                        color = Color.White,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Prompt when Accessibility is enabled but user hasn't picked any app to auto-translate yet
        if (isAccessibilityGranted && enabledAppsCount == 0) {
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(VeloColors.AccentOrangeSoft)
                    .clickable { onOpenAppsTab() }
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Translate,
                    contentDescription = null,
                    tint = VeloColors.AccentOrange,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Bạn chưa chọn App nào để tự dịch",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = VeloColors.TextPrimary
                    )
                    Text(
                        text = "VeloTrans chỉ tự dịch trên các App bạn bật cho phép",
                        fontSize = 11.sp,
                        color = VeloColors.TextSecondary
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(VeloColors.AccentOrange)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "Chọn App",
                        color = Color.White,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Compact Permission Strip if Accessibility, Overlay fallback, or Notification permission is pending
        val needsOverlayFallback = isAccessibilityGranted && !runtime.isOverlayAttached && !isOverlayGranted
        if (!isAccessibilityGranted || !isNotificationGranted || needsOverlayFallback) {
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(VeloColors.AccentOrangeSoft)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.AccessibilityNew,
                    contentDescription = null,
                    tint = VeloColors.AccentOrange,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            !isAccessibilityGranted -> "Cần bật Trợ năng để dịch trực tiếp"
                            needsOverlayFallback -> "Cần quyền Hiển thị trên ứng dụng khác"
                            else -> "Cho phép thông báo để điều khiển nhanh"
                        },
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = VeloColors.TextPrimary
                    )
                    Text(
                        text = "Không cản trở thao tác · Tự khóa App Ngân hàng",
                        fontSize = 11.sp,
                        color = VeloColors.TextSecondary
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(VeloColors.Charcoal)
                        .clickable {
                            when {
                                !isAccessibilityGranted -> onOpenAccessibilitySettings()
                                needsOverlayFallback -> onOpenOverlaySettings()
                                else -> onRequestNotificationPermission()
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    Text(
                        text = "Bật ngay",
                        color = Color.White,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // 3. TOP BENTO GRID (EXACT 2-column structure of the reference image!)
        // Left column: 2 stacked dark charcoal cards; Right column: 1 tall light card with big orange pill toggle
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(254.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Left Column: 2 Stacked Dark Cards
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Top Dark Card (Audio-player inspired live notification status widget)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(24.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(VeloColors.CardDarkTopStart, VeloColors.CardDarkTopEnd)
                            )
                        )
                        .clickable { onOpenAppsTab() }
                        .padding(14.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.NotificationsActive,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Thanh thông báo",
                                color = Color.White.copy(alpha = 0.85f),
                                fontSize = 10.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        // Minimalist decorative waveform bars (signature visual motif from mockup)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(22.dp),
                            horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val heights = listOf(8, 16, 12, 20, 14, 22, 10, 18, 12, 16, 9, 14)
                            heights.forEachIndexed { i, h ->
                                Box(
                                    modifier = Modifier
                                        .width(2.5.dp)
                                        .height(h.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (settings.masterEnabled && i % 3 == 0) {
                                                VeloColors.AccentOrange
                                            } else {
                                                Color.White.copy(alpha = 0.65f)
                                            }
                                        )
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(CircleShape)
                                    .background(Color.White)
                                    .clickable { onToggleMaster(!settings.masterEnabled) },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (settings.masterEnabled) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    tint = VeloColors.Charcoal,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = "$enabledAppsCount App tự dịch",
                                    color = Color.White,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Chạm chọn App",
                                    color = Color.White.copy(alpha = 0.7f),
                                    fontSize = 10.sp,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                // Bottom Dark Card (Thermostat 23°C inspired Language Direction Card)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(24.dp))
                        .background(
                            Brush.linearGradient(
                                listOf(VeloColors.CardDarkBottomStart, VeloColors.CardDarkBottomEnd)
                            )
                        )
                        .clickable { showSourcePicker = true }
                        .padding(14.dp)
                ) {
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = "Ngôn ngữ dịch",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "${sourceOpt.displayName} $arrow ${targetOpt.displayName}",
                                color = Color.White.copy(alpha = 0.7f),
                                fontSize = 10.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Bottom
                        ) {
                            Text(
                                text = "${sourceOpt.shortCode}$arrow${targetOpt.shortCode}",
                                color = Color.White,
                                fontSize = 20.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = (-0.5).sp
                            )
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    imageVector = Icons.Rounded.SwapHoriz,
                                    contentDescription = null,
                                    tint = if (settings.bidirectionalEnabled) VeloColors.AccentOrange else Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = if (settings.bidirectionalEnabled) "2 chiều" else "Đầu vào",
                                    color = Color.White.copy(alpha = 0.8f),
                                    fontSize = 9.5.sp
                                )
                            }
                        }
                    }
                }
            }

            // Right Column: Tall Light Card (EXACT counterpart to "Air Conditioner")
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(26.dp))
                    .background(VeloColors.CardLight)
                    .clickable { onOpenSettingsTab() }
                    .padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Spacer(modifier = Modifier.height(6.dp))

                CardIconCircle(
                    icon = Icons.Rounded.Translate,
                    tint = if (settings.masterEnabled) VeloColors.Charcoal else VeloColors.TextSecondary,
                    size = 52.dp
                )

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "Dịch màn hình",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = VeloColors.TextPrimary,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (settings.masterEnabled) "Siêu nhanh · Trực tiếp" else "Đang tạm dừng",
                        fontSize = 11.5.sp,
                        color = VeloColors.TextSecondary,
                        textAlign = TextAlign.Center
                    )
                }

                SmartPillToggle(
                    checked = settings.masterEnabled,
                    onCheckedChange = onToggleMaster,
                    width = 96.dp,
                    height = 50.dp
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 4. BOTTOM BENTO ROW (EXACT counterpart to "Smart Lightning" & "Smart TV")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(194.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Bottom-Left: Bidirectional Reverse Translation (A <-> B)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(26.dp))
                    .background(VeloColors.CardLight)
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                CardIconCircle(icon = Icons.Rounded.SyncAlt)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "Dịch ngược",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = VeloColors.TextPrimary,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Song song ↔ Chat",
                        fontSize = 11.sp,
                        color = VeloColors.TextSecondary,
                        textAlign = TextAlign.Center
                    )
                }
                SmartPillToggle(
                    checked = settings.bidirectionalEnabled,
                    onCheckedChange = onToggleBidirectional,
                    width = 88.dp,
                    height = 46.dp
                )
            }

            // Bottom-Right: Keep Technical Terms ("Giữ nguyên từ chuyên ngành")
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(26.dp))
                    .background(VeloColors.CardLight)
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                CardIconCircle(icon = Icons.Rounded.Terminal)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "Chuyên ngành",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = VeloColors.TextPrimary,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Giữ nguyên thuật ngữ",
                        fontSize = 11.sp,
                        color = VeloColors.TextSecondary,
                        textAlign = TextAlign.Center
                    )
                }
                SmartPillToggle(
                    checked = settings.preserveTechnicalTerms,
                    onCheckedChange = onTogglePreserveTech,
                    width = 88.dp,
                    height = 46.dp
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 5. Compact Utility Strip: Skip App Settings + Live Color Sampler + Bank Guard status
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .background(VeloColors.CardLight)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = null,
                    tint = VeloColors.Charcoal,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column {
                    Text(
                        text = "Bỏ qua mục Cài đặt App",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = VeloColors.TextPrimary
                    )
                    Text(
                        text = "Giữ nguyên ngôn ngữ gốc trong Cài đặt",
                        fontSize = 11.sp,
                        color = VeloColors.TextSecondary
                    )
                }
            }
            CompactSmartToggle(
                checked = settings.skipAppSettingsScreens,
                onCheckedChange = onToggleSkipAppSettings
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Color Matching (MediaProjection) quick chip
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(if (runtime.isColorSamplerActive) VeloColors.SuccessBg else VeloColors.CardLight)
                    .clickable { onRequestColorSampler() }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.ColorLens,
                    contentDescription = null,
                    tint = if (runtime.isColorSamplerActive) VeloColors.SuccessGreen else VeloColors.Charcoal,
                    modifier = Modifier.size(18.dp)
                )
                Column {
                    Text(
                        text = "Khớp màu nền",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = VeloColors.TextPrimary
                    )
                    Text(
                        text = if (runtime.isColorSamplerActive) "Đang lấy màu live" else "Chạm để bật",
                        fontSize = 10.5.sp,
                        color = if (runtime.isColorSamplerActive) VeloColors.SuccessGreen else VeloColors.TextSecondary
                    )
                }
            }

            // Banking / High Security Guard indicator chip
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(20.dp))
                    .background(VeloColors.CardLight)
                    .clickable { onOpenSettingsTab() }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Security,
                    contentDescription = null,
                    tint = VeloColors.AccentOrange,
                    modifier = Modifier.size(18.dp)
                )
                Column {
                    Text(
                        text = "Khóa Ngân hàng",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = VeloColors.TextPrimary
                    )
                    Text(
                        text = "Tự động từ chối",
                        fontSize = 10.5.sp,
                        color = VeloColors.TextSecondary
                    )
                }
            }
        }
    }

    if (showSourcePicker) {
        LanguagePickerBottomSheet(
            title = "Ngôn ngữ đầu vào",
            subtitle = "Mặc định là Tự động nhận biết ngôn ngữ trên màn hình",
            options = SupportedLanguages.SOURCE_LANGUAGES,
            selectedCode = settings.sourceLanguage,
            onSelectCode = { code -> if (code != null) onSelectSourceLang(code) },
            onDismiss = { showSourcePicker = false }
        )
    }

    if (showTargetPicker) {
        LanguagePickerBottomSheet(
            title = "Ngôn ngữ đầu ra",
            subtitle = "Luôn giữ cố định trừ khi bạn chủ động thay đổi",
            options = SupportedLanguages.TARGET_LANGUAGES,
            selectedCode = settings.targetLanguage,
            onSelectCode = { code -> if (code != null) onSelectTargetLang(code) },
            onDismiss = { showTargetPicker = false }
        )
    }
}
