package com.velotrans.screentranslate.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velotrans.screentranslate.data.AppTranslationConfig
import com.velotrans.screentranslate.data.BidirectionalMode
import com.velotrans.screentranslate.data.GlobalSettings
import com.velotrans.screentranslate.data.InstalledAppInfo
import com.velotrans.screentranslate.data.SupportedLanguages
import com.velotrans.screentranslate.ui.components.CompactSmartToggle
import com.velotrans.screentranslate.ui.components.LanguagePickerBottomSheet
import com.velotrans.screentranslate.ui.components.SegmentedPillTabs
import com.velotrans.screentranslate.ui.theme.VeloColors

@Composable
fun AppsManagerScreen(
    settings: GlobalSettings,
    installedApps: List<InstalledAppInfo>,
    isLoading: Boolean,
    getAppIcon: (String) -> Drawable?,
    onToggleAppEnabled: (String, Boolean) -> Unit,
    onUpdateAppConfig: (String, Boolean, String?, String?, BidirectionalMode) -> Unit,
    showHeader: Boolean = true,
    modifier: Modifier = Modifier
) {
    var searchQuery by remember { mutableStateOf("") }
    var filterIndex by remember { mutableIntStateOf(0) } // 0: All, 1: Enabled, 2: Messaging, 3: Security
    var editingApp by remember { mutableStateOf<InstalledAppInfo?>(null) }

    val filters = listOf("Tất cả", "Đã bật", "Nhắn tin", "Bảo mật")

    val filteredApps = remember(installedApps, searchQuery, filterIndex, settings.appConfigs) {
        installedApps.filter { app ->
            val matchesQuery = searchQuery.isBlank() ||
                app.label.contains(searchQuery, ignoreCase = true) ||
                app.packageName.contains(searchQuery, ignoreCase = true)
            val matchesFilter = when (filterIndex) {
                1 -> settings.isAppAutoTranslateEnabled(app.packageName)
                2 -> app.isMessagingApp
                3 -> app.isSecurityBlocked
                else -> true
            }
            matchesQuery && matchesFilter
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(VeloColors.CanvasWhite)
            .padding(horizontal = if (showHeader) 20.dp else 0.dp)
    ) {
        if (showHeader) {
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "Ứng dụng tự động dịch",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = VeloColors.TextPrimary
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Chọn App muốn tự dịch khi mở. Chạm vào từng App để đặt ngôn ngữ riêng.",
                fontSize = 12.5.sp,
                color = VeloColors.TextSecondary
            )
            Spacer(modifier = Modifier.height(14.dp))
        }

        // Search Bar
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = {
                Text("Tìm ứng dụng...", fontSize = 13.5.sp, color = VeloColors.TextSecondary)
            },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = null,
                    tint = VeloColors.TextSecondary,
                    modifier = Modifier.size(20.dp)
                )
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

        // Filter Chips
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(filters.indices.toList()) { idx ->
                val selected = filterIndex == idx
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (selected) VeloColors.Charcoal else VeloColors.CardLight)
                        .clickable { filterIndex = idx }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = filters[idx],
                        color = if (selected) Color.White else VeloColors.TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (isLoading) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = VeloColors.AccentOrange)
            }
        } else if (filteredApps.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Không tìm thấy ứng dụng phù hợp",
                    color = VeloColors.TextSecondary,
                    fontSize = 13.5.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filteredApps, key = { it.packageName }) { app ->
                    val cfg = settings.appConfigs[app.packageName]
                    val isEnabled = !app.isSecurityBlocked && cfg?.enabled == true
                    val effSrc = SupportedLanguages.findByCode(cfg?.sourceLanguage ?: settings.sourceLanguage)
                    val effTgt = SupportedLanguages.findTargetByCode(cfg?.targetLanguage ?: settings.targetLanguage)
                    val hasCustomLang = cfg?.sourceLanguage != null || cfg?.targetLanguage != null
                    val arrow = when {
                        cfg?.bidirectionalMode == BidirectionalMode.FORCE_ON -> "↔"
                        cfg?.bidirectionalMode == BidirectionalMode.FORCE_OFF -> "→"
                        app.isMessagingApp && settings.autoBidirectionalForMessaging -> "↔"
                        settings.bidirectionalEnabled -> "↔"
                        else -> "→"
                    }

                    AppItemRow(
                        app = app,
                        iconDrawable = remember(app.packageName) { getAppIcon(app.packageName) },
                        enabled = isEnabled,
                        langSummary = "${effSrc.shortCode} $arrow ${effTgt.shortCode}",
                        hasCustomLang = hasCustomLang,
                        onToggle = { onToggleAppEnabled(app.packageName, it) },
                        onClickRow = {
                            if (!app.isSecurityBlocked) {
                                editingApp = app
                            }
                        }
                    )
                }
                item { Spacer(modifier = Modifier.height(12.dp)) }
            }
        }
    }

    editingApp?.let { targetApp ->
        val existing = settings.appConfigs[targetApp.packageName]
            ?: AppTranslationConfig(packageName = targetApp.packageName, enabled = false)
        PerAppConfigBottomSheet(
            app = targetApp,
            existingConfig = existing,
            globalSettings = settings,
            onSave = { updated ->
                onUpdateAppConfig(
                    updated.packageName,
                    updated.enabled,
                    updated.sourceLanguage,
                    updated.targetLanguage,
                    updated.bidirectionalMode
                )
                editingApp = null
            },
            onDismiss = { editingApp = null }
        )
    }
}

@Composable
private fun AppItemRow(
    app: InstalledAppInfo,
    iconDrawable: Drawable?,
    enabled: Boolean,
    langSummary: String,
    hasCustomLang: Boolean,
    onToggle: (Boolean) -> Unit,
    onClickRow: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(if (app.isSecurityBlocked) VeloColors.DangerBg else VeloColors.CardLight)
            .clickable(enabled = !app.isSecurityBlocked, onClick = onClickRow)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppIconThumbnail(drawable = iconDrawable)

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = app.label,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = VeloColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(3.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (app.isSecurityBlocked) {
                    Icon(
                        imageVector = Icons.Rounded.Lock,
                        contentDescription = null,
                        tint = VeloColors.DangerRed,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "Ngân hàng / Bảo mật · Tự từ chối",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = VeloColors.DangerRed,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    if (app.isMessagingApp) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(VeloColors.AccentOrangeSoft)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Chat,
                                contentDescription = null,
                                tint = VeloColors.AccentOrange,
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = "Tự bật ↔",
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = VeloColors.AccentOrange
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (hasCustomLang) VeloColors.Charcoal else Color.White)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (hasCustomLang) "Riêng: $langSummary" else langSummary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (hasCustomLang) Color.White else VeloColors.TextSecondary
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        if (app.isSecurityBlocked) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.7f))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "Khóa",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = VeloColors.DangerRed
                )
            }
        } else {
            CompactSmartToggle(
                checked = enabled,
                onCheckedChange = onToggle
            )
        }
    }
}

@Composable
private fun AppIconThumbnail(drawable: Drawable?) {
    val bitmap = remember(drawable) {
        if (drawable == null) null
        else runCatching {
            val size = 96
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
            bmp.asImageBitmap()
        }.getOrNull()
    }

    if (bitmap != null) {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(12.dp))
        )
    } else {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Translate,
                contentDescription = null,
                tint = VeloColors.Charcoal,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PerAppConfigBottomSheet(
    app: InstalledAppInfo,
    existingConfig: AppTranslationConfig,
    globalSettings: GlobalSettings,
    onSave: (AppTranslationConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var enabled by remember { mutableStateOf(existingConfig.enabled) }
    var sourceCode by remember { mutableStateOf(existingConfig.sourceLanguage) }
    var targetCode by remember { mutableStateOf(existingConfig.targetLanguage) }
    var bidiMode by remember { mutableStateOf(existingConfig.bidirectionalMode) }

    var pickSource by remember { mutableStateOf(false) }
    var pickTarget by remember { mutableStateOf(false) }

    val globalSourceLabel = SupportedLanguages.findByCode(globalSettings.sourceLanguage).displayName
    val globalTargetLabel = SupportedLanguages.findTargetByCode(globalSettings.targetLanguage).displayName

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
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = app.label,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = VeloColors.TextPrimary
            )
            Text(
                text = "Ngôn ngữ tự động kích hoạt khi mở ứng dụng này",
                fontSize = 12.5.sp,
                color = VeloColors.TextSecondary
            )

            Spacer(modifier = Modifier.height(16.dp))

            // Enable switch
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(VeloColors.CardLight)
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Tự động dịch khi vào App này",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = VeloColors.TextPrimary
                )
                CompactSmartToggle(checked = enabled, onCheckedChange = { enabled = it })
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Per-app Source & Target language selectors
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(20.dp))
                        .background(VeloColors.CardLight)
                        .clickable { pickSource = true }
                        .padding(14.dp)
                ) {
                    Text(
                        text = "Ngôn ngữ đầu vào",
                        fontSize = 11.sp,
                        color = VeloColors.TextSecondary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (sourceCode == null) "Mặc định ($globalSourceLabel)"
                        else SupportedLanguages.findByCode(sourceCode).displayName,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = VeloColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(20.dp))
                        .background(VeloColors.CardLight)
                        .clickable { pickTarget = true }
                        .padding(14.dp)
                ) {
                    Text(
                        text = "Ngôn ngữ đầu ra",
                        fontSize = 11.sp,
                        color = VeloColors.TextSecondary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = if (targetCode == null) "Mặc định ($globalTargetLabel)"
                        else SupportedLanguages.findTargetByCode(targetCode).displayName,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = VeloColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "Dịch ngược song song (Đầu vào ↔ Đầu ra)",
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = VeloColors.TextPrimary
            )
            Spacer(modifier = Modifier.height(8.dp))

            val bidiIndex = when (bidiMode) {
                BidirectionalMode.AUTO_BY_APP_TYPE -> 0
                BidirectionalMode.FORCE_ON -> 1
                BidirectionalMode.FORCE_OFF -> 2
            }
            SegmentedPillTabs(
                tabs = listOf("Tự động", "Luôn bật ↔", "Luôn tắt →"),
                selectedIndex = bidiIndex,
                onSelect = { idx ->
                    bidiMode = when (idx) {
                        1 -> BidirectionalMode.FORCE_ON
                        2 -> BidirectionalMode.FORCE_OFF
                        else -> BidirectionalMode.AUTO_BY_APP_TYPE
                    }
                }
            )

            Spacer(modifier = Modifier.height(20.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .clip(CircleShape)
                    .background(VeloColors.Charcoal)
                    .clickable {
                        onSave(
                            AppTranslationConfig(
                                packageName = app.packageName,
                                enabled = enabled,
                                sourceLanguage = sourceCode,
                                targetLanguage = targetCode,
                                bidirectionalMode = bidiMode
                            )
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "LƯU CẤU HÌNH APP",
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.5.sp
                )
            }
        }
    }

    if (pickSource) {
        LanguagePickerBottomSheet(
            title = "Đầu vào cho ${app.label}",
            options = SupportedLanguages.SOURCE_LANGUAGES,
            selectedCode = sourceCode,
            showInheritGlobalOption = true,
            inheritGlobalLabel = "Theo mặc định ($globalSourceLabel)",
            onSelectCode = { sourceCode = it },
            onDismiss = { pickSource = false }
        )
    }

    if (pickTarget) {
        LanguagePickerBottomSheet(
            title = "Đầu ra cho ${app.label}",
            options = SupportedLanguages.TARGET_LANGUAGES,
            selectedCode = targetCode,
            showInheritGlobalOption = true,
            inheritGlobalLabel = "Theo mặc định ($globalTargetLabel)",
            onSelectCode = { targetCode = it },
            onDismiss = { pickTarget = false }
        )
    }
}
