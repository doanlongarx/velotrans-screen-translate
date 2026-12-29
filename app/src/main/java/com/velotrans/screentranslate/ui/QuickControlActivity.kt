package com.velotrans.screentranslate.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velotrans.screentranslate.VeloTransApp
import com.velotrans.screentranslate.data.SupportedLanguages
import com.velotrans.screentranslate.service.ScreenTranslateAccessibilityService
import com.velotrans.screentranslate.ui.theme.VeloColors
import com.velotrans.screentranslate.ui.theme.VeloTransTheme

/**
 * Lightweight transparent overlay sheet launched straight from the Notification Control Panel
 * so the user can search and switch across all 150+ Google Translate–equivalent languages in 1 tap.
 */
class QuickControlActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_PICK_SOURCE
        val activePkg = intent.getStringExtra(EXTRA_ACTIVE_PACKAGE)
        val repo = VeloTransApp.instance.prefsRepository
        val settings = repo.current

        val isSource = mode == MODE_PICK_SOURCE
        val options = if (isSource) {
            SupportedLanguages.SOURCE_LANGUAGES
        } else {
            SupportedLanguages.TARGET_LANGUAGES
        }
        val currentCode = if (isSource) {
            settings.getEffectiveSourceLang(activePkg)
        } else {
            settings.getEffectiveTargetLang(activePkg)
        }

        val applyToActiveAppOnly = !activePkg.isNullOrBlank() && settings.isAppAutoTranslateEnabled(activePkg)
        val totalCount = SupportedLanguages.TARGET_LANGUAGES.size
        val offlineCount = SupportedLanguages.OFFLINE_LANGUAGES.size

        setContent {
            VeloTransTheme {
                var searchQuery by remember { mutableStateOf("") }
                var filterTab by remember { mutableIntStateOf(0) } // 0 = All, 1 = Offline, 2 = Popular

                val filtered = remember(searchQuery, filterTab) {
                    when (filterTab) {
                        1 -> SupportedLanguages.filterLanguages(options, searchQuery, onlyOffline = true)
                        2 -> SupportedLanguages.filterLanguages(options, searchQuery, onlyOffline = false)
                            .filter { it.code == SupportedLanguages.AUTO_CODE || it.isPopular }
                        else -> SupportedLanguages.filterLanguages(options, searchQuery, onlyOffline = false)
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { finish() },
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                            .background(VeloColors.CanvasWhite)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {}
                            .padding(horizontal = 20.dp, vertical = 18.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isSource) {
                                        "Ngôn ngữ đầu vào ($totalCount)"
                                    } else {
                                        "Ngôn ngữ đầu ra ($totalCount)"
                                    },
                                    fontSize = 17.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = VeloColors.TextPrimary
                                )
                                Text(
                                    text = if (isSource) {
                                        "Mặc định: Tự động nhận biết"
                                    } else {
                                        "Luôn cố định cho tới khi bạn đổi lại"
                                    },
                                    fontSize = 12.sp,
                                    color = VeloColors.TextSecondary
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(VeloColors.CardLight)
                                    .clickable { finish() },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Đóng",
                                    tint = VeloColors.Charcoal,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = {
                                Text(
                                    text = "Tìm ngôn ngữ (VD: Khmer, Lào, Hàn, zh-TW...)",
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
                                    modifier = Modifier.size(18.dp)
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

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                "Tất cả ($totalCount)",
                                "Offline ($offlineCount)",
                                "Phổ biến"
                            ).forEachIndexed { idx, label ->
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
                            modifier = Modifier.height(340.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(filtered, key = { it.code }) { option ->
                                val selected = option.code == currentCode
                                val modeTag = when {
                                    option.code == SupportedLanguages.AUTO_CODE -> "AI"
                                    option.supportsOffline -> "OFFLINE"
                                    else -> "ONLINE"
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(if (selected) VeloColors.Charcoal else VeloColors.CardLight)
                                        .clickable {
                                            if (isSource) {
                                                if (applyToActiveAppOnly && settings.appConfigs[activePkg]?.sourceLanguage != null) {
                                                    repo.setAppSourceLanguage(activePkg!!, option.code)
                                                } else {
                                                    repo.setSourceLanguage(option.code)
                                                }
                                            } else {
                                                if (applyToActiveAppOnly && settings.appConfigs[activePkg]?.targetLanguage != null) {
                                                    repo.setAppTargetLanguage(activePkg!!, option.code)
                                                } else {
                                                    repo.setTargetLanguage(option.code)
                                                }
                                            }
                                            ScreenTranslateAccessibilityService.instance?.triggerImmediateRefresh()
                                            finish()
                                        }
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
                                            text = option.shortCode,
                                            color = if (selected) Color.White else VeloColors.Charcoal,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = option.displayName,
                                            color = if (selected) Color.White else VeloColors.TextPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = option.nativeName,
                                            color = if (selected) Color.White.copy(alpha = 0.7f) else VeloColors.TextSecondary,
                                            fontSize = 11.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (!selected) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(
                                                    if (option.supportsOffline || option.code == SupportedLanguages.AUTO_CODE) {
                                                        VeloColors.SuccessBg
                                                    } else {
                                                        VeloColors.AccentOrangeSoft
                                                    }
                                                )
                                                .padding(horizontal = 7.dp, vertical = 3.dp)
                                        ) {
                                            Text(
                                                text = modeTag,
                                                color = if (option.supportsOffline || option.code == SupportedLanguages.AUTO_CODE) {
                                                    VeloColors.SuccessGreen
                                                } else {
                                                    VeloColors.AccentOrange
                                                },
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    } else {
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
                        }
                    }
                }
            }
        }
    }

    companion object {
        const val EXTRA_MODE = "extra_mode"
        const val EXTRA_ACTIVE_PACKAGE = "extra_active_pkg"
        const val MODE_PICK_SOURCE = "pick_source"
        const val MODE_PICK_TARGET = "pick_target"
    }
}
