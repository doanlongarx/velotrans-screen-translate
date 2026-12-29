package com.velotrans.screentranslate.ui.screens

import android.graphics.drawable.Drawable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velotrans.screentranslate.BuildConfig
import com.velotrans.screentranslate.data.BidirectionalMode
import com.velotrans.screentranslate.updater.AppUpdateManager
import com.velotrans.screentranslate.updater.UpdateUiState
import com.velotrans.screentranslate.data.GlobalSettings
import com.velotrans.screentranslate.data.InstalledAppInfo
import com.velotrans.screentranslate.data.RuntimeTranslationState
import com.velotrans.screentranslate.data.SupportedLanguages
import com.velotrans.screentranslate.ui.components.CircularFontScaleDial
import com.velotrans.screentranslate.ui.components.CompactSmartToggle
import com.velotrans.screentranslate.ui.components.LanguagePickerBottomSheet
import com.velotrans.screentranslate.ui.components.SegmentedPillTabs
import com.velotrans.screentranslate.ui.theme.VeloColors

/**
 * Settings Gear ("Bánh răng cài đặt") modeled directly after the right screen in the reference image:
 * - Top bar: Back arrow `<`, centered title, `...` menu
 * - 3-segment rounded pill tabs: Chung | Ứng dụng | Nâng cao
 * - Inside Chung: Interactive Circular Dial (font scale sync), Language direction controls,
 *   3 rounded-square quick toggles (Chuyên ngành | Mục Cài đặt | Ngân hàng), and full-width dark CTA pill button.
 * - Inside Ứng dụng: Per-app auto-translate & language selector directly inside the gear icon.
 * - Inside Nâng cao: Technical terms whitelist, skip app settings, messaging bidirectional auto-mode,
 *   color sampling / OCR, banking guard details, and offline ML Kit language packs.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsGearScreen(
    settings: GlobalSettings,
    runtime: RuntimeTranslationState,
    installedApps: List<InstalledAppInfo>,
    isLoadingApps: Boolean,
    downloadedModels: Set<String>,
    downloadingModels: Set<String>,
    getAppIcon: (String) -> Drawable?,
    onNavigateBack: () -> Unit,
    onToggleMaster: (Boolean) -> Unit,
    onSelectSourceLang: (String) -> Unit,
    onSelectTargetLang: (String) -> Unit,
    onAddExcludedLang: (String) -> Unit,
    onRemoveExcludedLang: (String) -> Unit,
    onToggleAutoSuggestForeign: (Boolean) -> Unit,
    onResetDismissedSuggestApps: () -> Unit,
    onToggleBidirectional: (Boolean) -> Unit,
    onToggleAutoBidiMessaging: (Boolean) -> Unit,
    onTogglePreserveTech: (Boolean) -> Unit,
    onAddCustomTechTerm: (String) -> Unit,
    onRemoveCustomTechTerm: (String) -> Unit,
    onToggleSkipAppSettings: (Boolean) -> Unit,
    onFontScaleChange: (Int) -> Unit,
    onRequestColorSampler: () -> Unit,
    onStopColorSampler: () -> Unit,
    onToggleAppEnabled: (String, Boolean) -> Unit,
    onUpdateAppConfig: (String, Boolean, String?, String?, BidirectionalMode) -> Unit,
    onDownloadModel: (String) -> Unit,
    onDeleteModel: (String) -> Unit,
    onClearCache: () -> Unit,
    updateState: UpdateUiState,
    onCheckUpdateClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedSegment by remember { mutableIntStateOf(0) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showSourcePicker by remember { mutableStateOf(false) }
    var showTargetPicker by remember { mutableStateOf(false) }
    var showExcludeLangPicker by remember { mutableStateOf(false) }
    var newTermInput by remember { mutableStateOf("") }
    var modelSearchQuery by remember { mutableStateOf("") }

    val sourceOpt = SupportedLanguages.findByCode(settings.sourceLanguage)
    val targetOpt = SupportedLanguages.findTargetByCode(settings.targetLanguage)
    val arrow = if (settings.bidirectionalEnabled) "↔" else "→"

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(VeloColors.CanvasWhite)
            .padding(horizontal = 20.dp)
            .padding(top = 12.dp)
    ) {
        // 1. Top Bar (`<`   Cài đặt dịch   `...`)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable { onNavigateBack() },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = "Quay lại",
                    tint = VeloColors.Charcoal,
                    modifier = Modifier.size(26.dp)
                )
            }

            Text(
                text = "Cài đặt dịch",
                fontSize = 17.5.sp,
                fontWeight = FontWeight.Bold,
                color = VeloColors.TextPrimary
            )

            Box {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .clickable { showOverflowMenu = true },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreHoriz,
                        contentDescription = "Tùy chọn thêm",
                        tint = VeloColors.Charcoal,
                        modifier = Modifier.size(24.dp)
                    )
                }
                DropdownMenu(
                    expanded = showOverflowMenu,
                    onDismissRequest = { showOverflowMenu = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Đặt lại cỡ chữ 100%") },
                        onClick = {
                            onFontScaleChange(100)
                            showOverflowMenu = false
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Xóa bộ nhớ đệm dịch (Cache)") },
                        onClick = {
                            onClearCache()
                            showOverflowMenu = false
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Kiểm tra cập nhật (v${BuildConfig.VERSION_NAME})") },
                        onClick = {
                            showOverflowMenu = false
                            onCheckUpdateClick()
                        }
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 2. 3-Segment Pill Tabs (EXACT look of Cool | Dry | Fan)
        SegmentedPillTabs(
            tabs = listOf("Chung", "Ứng dụng", "Nâng cao"),
            selectedIndex = selectedSegment,
            onSelect = { selectedSegment = it }
        )

        Spacer(modifier = Modifier.height(16.dp))

        // 3. Segment Content
        when (selectedSegment) {
            0 -> {
                // GENERAL TAB — Faithful to the right-side screen in the mockup!
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Spacer(modifier = Modifier.height(4.dp))

                    // Interactive Circular Thermostat-style Dial for Synchronized Font Size Scale
                    CircularFontScaleDial(
                        percent = settings.fontScalePercent,
                        onPercentChange = onFontScaleChange,
                        subtitle = "Cỡ chữ đồng bộ"
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    // Compact Language Pair Row (Input -> / <-> Output)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(VeloColors.CardLight)
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White)
                                .clickable { showSourcePicker = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${sourceOpt.displayName} ▾",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = VeloColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Box(
                            modifier = Modifier
                                .padding(horizontal = 8.dp)
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    if (settings.bidirectionalEnabled) VeloColors.AccentOrange else Color.Transparent
                                )
                                .clickable { onToggleBidirectional(!settings.bidirectionalEnabled) },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = arrow,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (settings.bidirectionalEnabled) Color.White else VeloColors.Charcoal
                            )
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(42.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(VeloColors.Charcoal)
                                .clickable { showTargetPicker = true },
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "${targetOpt.displayName} ▾",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    // 3 Rounded-Square Feature Tiles (EXACT look of 4 Hours | High | Echo)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        QuickSquareFeatureTile(
                            icon = Icons.Rounded.Terminal,
                            value = if (settings.preserveTechnicalTerms) "Giữ nguyên" else "Dịch hết",
                            label = "Chuyên ngành",
                            active = settings.preserveTechnicalTerms,
                            onClick = { onTogglePreserveTech(!settings.preserveTechnicalTerms) },
                            modifier = Modifier.weight(1f)
                        )
                        QuickSquareFeatureTile(
                            icon = Icons.Rounded.Tune,
                            value = if (settings.skipAppSettingsScreens) "Không dịch" else "Có dịch",
                            label = "Mục Cài đặt",
                            active = settings.skipAppSettingsScreens,
                            onClick = { onToggleSkipAppSettings(!settings.skipAppSettingsScreens) },
                            modifier = Modifier.weight(1f)
                        )
                        QuickSquareFeatureTile(
                            icon = Icons.Rounded.Security,
                            value = "Tự từ chối",
                            label = "Ngân hàng",
                            active = true,
                            onClick = { selectedSegment = 2 },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(modifier = Modifier.height(18.dp))

                    // Full-width Dark Charcoal Pill CTA Button (EXACT look of TURN OFF)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .clip(CircleShape)
                            .background(if (settings.masterEnabled) VeloColors.Charcoal else VeloColors.AccentOrange)
                            .clickable { onToggleMaster(!settings.masterEnabled) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (settings.masterEnabled) "TẠM DỪNG DỊCH" else "BẮT ĐẦU DỊCH NGAY",
                            color = Color.White,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                }
            }

            1 -> {
                // PER-APP TAB inside Gear Settings
                AppsManagerScreen(
                    settings = settings,
                    installedApps = installedApps,
                    isLoading = isLoadingApps,
                    getAppIcon = getAppIcon,
                    onToggleAppEnabled = onToggleAppEnabled,
                    onUpdateAppConfig = onUpdateAppConfig,
                    showHeader = false,
                    modifier = Modifier.weight(1f)
                )
            }

            2 -> {
                // ADVANCED PROTECTION, CUSTOM JARGON & OFFLINE MODELS TAB
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 0. Excluded Languages ("Ngôn ngữ loại trừ không cần dịch") + Auto-Suggest Foreign Apps
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(VeloColors.CardLight)
                            .padding(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Block,
                                    contentDescription = null,
                                    tint = VeloColors.AccentOrange,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = "Ngôn ngữ loại trừ (Không dịch)",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = VeloColors.TextPrimary
                                    )
                                    Text(
                                        text = "Bỏ qua không dịch và không gợi ý dịch trên các ngôn ngữ bạn đã biết",
                                        fontSize = 11.5.sp,
                                        color = VeloColors.TextSecondary
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(VeloColors.Charcoal)
                                    .clickable { showExcludeLangPicker = true }
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Add,
                                        contentDescription = "Thêm ngôn ngữ loại trừ",
                                        tint = Color.White,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = "Thêm",
                                        color = Color.White,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            // Output language is always implicitly excluded
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(VeloColors.Charcoal)
                                    .padding(horizontal = 11.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    text = "${targetOpt.displayName} (Đầu ra)",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
                                )
                            }

                            settings.excludedLanguages
                                .filter { it != settings.targetLanguage }
                                .sorted()
                                .forEach { code ->
                                    val opt = SupportedLanguages.findByCode(code)
                                    Row(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(Color.White)
                                            .padding(horizontal = 11.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Text(
                                            text = "${opt.displayName} (${opt.shortCode})",
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = VeloColors.TextPrimary
                                        )
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Bỏ loại trừ",
                                            tint = VeloColors.TextSecondary,
                                            modifier = Modifier
                                                .size(14.dp)
                                                .clickable { onRemoveExcludedLang(code) }
                                        )
                                    }
                                }
                        }
                    }

                    // 0b. Auto-Suggest when opening any app using a non-excluded foreign language
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(VeloColors.CardLight)
                            .padding(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = VeloColors.AccentOrange,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = "Tự gợi ý dịch khi mở App ngoại ngữ",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = VeloColors.TextPrimary
                                    )
                                    Text(
                                        text = "Tự hỏi có muốn dịch không khi mở app dùng ngôn ngữ ngoài danh sách loại trừ",
                                        fontSize = 11.5.sp,
                                        color = VeloColors.TextSecondary
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            CompactSmartToggle(
                                checked = settings.autoSuggestForeignApps,
                                onCheckedChange = onToggleAutoSuggestForeign
                            )
                        }
                        if (settings.dismissedSuggestPackages.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Đặt lại ${settings.dismissedSuggestPackages.size} ứng dụng đã chọn 'Không hỏi lại'",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = VeloColors.AccentOrange,
                                modifier = Modifier.clickable { onResetDismissedSuggestApps() }
                            )
                        }
                    }

                    // 1. Keep Technical Terms + Custom Whitelist
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(VeloColors.CardLight)
                            .padding(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Terminal,
                                    contentDescription = null,
                                    tint = VeloColors.AccentOrange,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column {
                                    Text(
                                        text = "Giữ nguyên từ ngữ chuyên ngành",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = VeloColors.TextPrimary
                                    )
                                    Text(
                                        text = "Không dịch thuật ngữ IT, AI, tài chính, y khoa, mã nguồn",
                                        fontSize = 11.5.sp,
                                        color = VeloColors.TextSecondary
                                    )
                                }
                            }
                            CompactSmartToggle(
                                checked = settings.preserveTechnicalTerms,
                                onCheckedChange = onTogglePreserveTech
                            )
                        }

                        if (settings.preserveTechnicalTerms) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = newTermInput,
                                    onValueChange = { newTermInput = it },
                                    placeholder = {
                                        Text("Thêm từ chuyên ngành riêng...", fontSize = 12.5.sp)
                                    },
                                    singleLine = true,
                                    shape = CircleShape,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedContainerColor = Color.White,
                                        unfocusedContainerColor = Color.White,
                                        focusedBorderColor = VeloColors.Charcoal,
                                        unfocusedBorderColor = Color.Transparent
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .background(VeloColors.Charcoal)
                                        .clickable {
                                            if (newTermInput.isNotBlank()) {
                                                onAddCustomTechTerm(newTermInput)
                                                newTermInput = ""
                                            }
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Add,
                                        contentDescription = "Thêm từ",
                                        tint = Color.White
                                    )
                                }
                            }

                            if (settings.customTechnicalTerms.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(10.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    settings.customTechnicalTerms.sorted().forEach { term ->
                                        Row(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(Color.White)
                                                .padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text(
                                                text = term,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = VeloColors.TextPrimary
                                            )
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "Xóa",
                                                tint = VeloColors.TextSecondary,
                                                modifier = Modifier
                                                    .size(14.dp)
                                                    .clickable { onRemoveCustomTechTerm(term) }
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 2. Keep Language inside App "Settings" screens
                    SettingsToggleCard(
                        icon = Icons.Rounded.Tune,
                        title = "Giữ nguyên ngôn ngữ trong mục Cài đặt",
                        subtitle = "Không dịch khi bạn đang mở màn hình Cài đặt (Settings) của các ứng dụng khác",
                        checked = settings.skipAppSettingsScreens,
                        onCheckedChange = onToggleSkipAppSettings
                    )

                    // 3. Auto-Bidirectional on Messaging Apps
                    SettingsToggleCard(
                        icon = Icons.AutoMirrored.Rounded.Chat,
                        title = "Tự động dịch ngược (↔) trên App nhắn tin",
                        subtitle = "Tự tích chọn dịch ngược song song khi vào Zalo, Messenger, WhatsApp, Telegram...",
                        checked = settings.autoBidirectionalForMessaging,
                        onCheckedChange = onToggleAutoBidiMessaging
                    )

                    // 4. Exact Pixel Color Matching & OCR Fallback
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(VeloColors.CardLight)
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ColorLens,
                                contentDescription = null,
                                tint = if (runtime.isColorSamplerActive) VeloColors.SuccessGreen else VeloColors.Charcoal,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "Khớp màu nền chuẩn & OCR Game/Ảnh",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = VeloColors.TextPrimary
                                )
                                Text(
                                    text = if (runtime.isColorSamplerActive) {
                                        "Đang lấy mẫu màu nền trực tiếp theo thời gian thực"
                                    } else {
                                        "Bật để ghi đè trùng 100% màu nền chữ gốc & hỗ trợ OCR"
                                    },
                                    fontSize = 11.5.sp,
                                    color = VeloColors.TextSecondary
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(
                                    if (runtime.isColorSamplerActive) VeloColors.Charcoal else VeloColors.AccentOrange
                                )
                                .clickable {
                                    if (runtime.isColorSamplerActive) onStopColorSampler()
                                    else onRequestColorSampler()
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = if (runtime.isColorSamplerActive) "Tắt" else "Bật",
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    // 5. Banking & High-Security Guard Banner
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(VeloColors.DangerBg)
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Security,
                            contentDescription = null,
                            tint = VeloColors.DangerRed,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Tự động từ chối App Ngân hàng & Bảo mật cao",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = VeloColors.DangerRed
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Luôn tự động ngừng dịch và xóa lớp phủ ngay lập tức trên app ngân hàng, ví điện tử, VNeID, OTP, trình quản lý mật khẩu và màn hình nhập mã PIN.",
                                fontSize = 11.5.sp,
                                color = VeloColors.TextPrimary
                            )
                        }
                    }

                    // 6. In-App Direct Update Card (GitHub Releases)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(VeloColors.CardLight)
                            .clickable { onCheckUpdateClick() }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SystemUpdate,
                                contentDescription = null,
                                tint = VeloColors.AccentOrange,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "Cập nhật trực tiếp (v${BuildConfig.VERSION_NAME})",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = VeloColors.TextPrimary
                                )
                                Text(
                                    text = when (updateState) {
                                        is UpdateUiState.UpdateAvailable ->
                                            "Có bản mới v${updateState.release.versionName} trên GitHub!"
                                        is UpdateUiState.ReadyToInstall ->
                                            "Đã tải v${updateState.release.versionName} · Chạm để cài"
                                        is UpdateUiState.UpToDate ->
                                            "Đang là phiên bản mới nhất · ${AppUpdateManager.repoSlug}"
                                        is UpdateUiState.Checking -> "Đang kiểm tra bản mới..."
                                        else -> "Tải & cài bản mới trực tiếp từ GitHub Releases"
                                    },
                                    fontSize = 11.5.sp,
                                    color = if (updateState is UpdateUiState.UpdateAvailable) {
                                        VeloColors.AccentOrange
                                    } else {
                                        VeloColors.TextSecondary
                                    }
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(
                                    if (updateState is UpdateUiState.UpdateAvailable) {
                                        VeloColors.AccentOrange
                                    } else {
                                        VeloColors.Charcoal
                                    }
                                )
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = if (updateState is UpdateUiState.UpdateAvailable) "Cập nhật" else "Kiểm tra",
                                color = Color.White,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    // 7. Offline ML Kit Language Packs (All 59 Offline Models + 240+ Total Coverage Info)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(VeloColors.CardLight)
                            .padding(16.dp)
                    ) {
                        val totalSupported = SupportedLanguages.TARGET_LANGUAGES.size
                        val totalOffline = SupportedLanguages.OFFLINE_LANGUAGES.size
                        val downloadedCount = SupportedLanguages.OFFLINE_LANGUAGES.count {
                            it.mlKitCode != null && it.mlKitCode in downloadedModels
                        }

                        Text(
                            text = "Gói Offline ($downloadedCount/$totalOffline) · Tổng $totalSupported ngôn ngữ",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = VeloColors.TextPrimary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "59 ngôn ngữ dịch 100% offline không độ trễ; hơn ${totalSupported - totalOffline} ngôn ngữ mở rộng (Khmer, Lào, Myanmar, Trung Phồn thể...) dịch siêu tốc qua cụm dịch thông minh.",
                            fontSize = 11.5.sp,
                            color = VeloColors.TextSecondary
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = modelSearchQuery,
                            onValueChange = { modelSearchQuery = it },
                            placeholder = {
                                Text("Tìm trong $totalOffline gói offline...", fontSize = 12.5.sp)
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = null,
                                    tint = VeloColors.TextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            singleLine = true,
                            shape = CircleShape,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = Color.White,
                                unfocusedContainerColor = Color.White,
                                focusedBorderColor = VeloColors.Charcoal,
                                unfocusedBorderColor = Color.Transparent
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(10.dp))

                        val offlineFiltered = remember(modelSearchQuery, downloadedModels) {
                            SupportedLanguages.filterLanguages(
                                SupportedLanguages.OFFLINE_LANGUAGES,
                                modelSearchQuery,
                                onlyOffline = true
                            ).sortedByDescending {
                                it.mlKitCode != null && it.mlKitCode in downloadedModels
                            }
                        }

                        offlineFiltered.forEach { lang ->
                            val mlCode = lang.mlKitCode ?: lang.code
                            val isDownloaded = mlCode in downloadedModels
                            val isDownloading = lang.code in downloadingModels || mlCode in downloadingModels
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${lang.displayName} (${lang.shortCode})",
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = VeloColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = when {
                                            isDownloading -> "Đang tải gói offline..."
                                            isDownloaded -> "Đã tải offline · Sẵn sàng 0ms mạng"
                                            else -> "Chưa tải (dịch tức thì & tự tải ngầm)"
                                        },
                                        fontSize = 11.sp,
                                        color = if (isDownloaded) VeloColors.SuccessGreen else VeloColors.TextSecondary
                                    )
                                }

                                Spacer(modifier = Modifier.width(8.dp))

                                if (isDownloading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(22.dp),
                                        strokeWidth = 2.5.dp,
                                        color = VeloColors.AccentOrange
                                    )
                                } else if (isDownloaded) {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(Color.White)
                                            .clickable { onDeleteModel(lang.code) },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.DeleteOutline,
                                            contentDescription = "Xóa gói",
                                            tint = VeloColors.TextSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(VeloColors.Charcoal)
                                            .clickable { onDownloadModel(lang.code) }
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.CloudDownload,
                                                contentDescription = null,
                                                tint = Color.White,
                                                modifier = Modifier.size(14.dp)
                                            )
                                            Text(
                                                text = "Tải",
                                                color = Color.White,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        }
    }

    if (showSourcePicker) {
        LanguagePickerBottomSheet(
            title = "Ngôn ngữ đầu vào",
            subtitle = "Mặc định: Tự động nhận biết ngôn ngữ",
            options = SupportedLanguages.SOURCE_LANGUAGES,
            selectedCode = settings.sourceLanguage,
            onSelectCode = { code -> if (code != null) onSelectSourceLang(code) },
            onDismiss = { showSourcePicker = false }
        )
    }

    if (showTargetPicker) {
        LanguagePickerBottomSheet(
            title = "Ngôn ngữ đầu ra",
            subtitle = "Luôn không đổi trừ khi bạn chủ động thay đổi",
            options = SupportedLanguages.TARGET_LANGUAGES,
            selectedCode = settings.targetLanguage,
            onSelectCode = { code -> if (code != null) onSelectTargetLang(code) },
            onDismiss = { showTargetPicker = false }
        )
    }

    if (showExcludeLangPicker) {
        LanguagePickerBottomSheet(
            title = "Thêm ngôn ngữ loại trừ",
            subtitle = "Chọn ngôn ngữ bạn không cần dịch (sẽ giữ nguyên và không hiện gợi ý)",
            options = SupportedLanguages.TARGET_LANGUAGES,
            selectedCode = null,
            onSelectCode = { code -> if (code != null) onAddExcludedLang(code) },
            onDismiss = { showExcludeLangPicker = false }
        )
    }
}

@Composable
private fun QuickSquareFeatureTile(
    icon: ImageVector,
    value: String,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .height(110.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(VeloColors.CardLight)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (active) VeloColors.AccentOrange else VeloColors.Charcoal,
            modifier = Modifier.size(22.dp)
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = value,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                color = VeloColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                fontSize = 11.sp,
                color = VeloColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun SettingsToggleCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(VeloColors.CardLight)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = VeloColors.Charcoal,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = VeloColors.TextPrimary
                )
                Text(
                    text = subtitle,
                    fontSize = 11.5.sp,
                    color = VeloColors.TextSecondary
                )
            }
        }
        Spacer(modifier = Modifier.width(8.dp))
        CompactSmartToggle(checked = checked, onCheckedChange = onCheckedChange)
    }
}
