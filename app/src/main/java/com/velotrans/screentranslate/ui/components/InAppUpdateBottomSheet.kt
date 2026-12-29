package com.velotrans.screentranslate.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.velotrans.screentranslate.BuildConfig
import com.velotrans.screentranslate.ui.theme.VeloColors
import com.velotrans.screentranslate.updater.AppUpdateManager
import com.velotrans.screentranslate.updater.ReleaseInfo
import com.velotrans.screentranslate.updater.UpdateUiState

/**
 * Clean smart-home styled modal sheet for checking, downloading, and installing
 * updates directly from GitHub Releases inside VeloTrans.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InAppUpdateBottomSheet(
    updateState: UpdateUiState,
    onCheckAgain: () -> Unit,
    onStartDownload: (ReleaseInfo) -> Unit,
    onCancelDownload: () -> Unit,
    onInstallNow: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = {
            if (updateState !is UpdateUiState.Downloading) onDismiss()
        },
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(VeloColors.AccentOrangeSoft),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = null,
                            tint = VeloColors.AccentOrange,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Cập nhật trực tiếp",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = VeloColors.TextPrimary
                        )
                        Text(
                            text = "GitHub · ${AppUpdateManager.repoSlug}",
                            fontSize = 11.5.sp,
                            color = VeloColors.TextSecondary
                        )
                    }
                }

                if (updateState !is UpdateUiState.Downloading) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(VeloColors.CardLight)
                            .clickable { onDismiss() },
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
            }

            Spacer(modifier = Modifier.height(18.dp))

            when (updateState) {
                is UpdateUiState.Idle,
                is UpdateUiState.Checking -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(VeloColors.CardLight)
                            .padding(20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.5.dp,
                            color = VeloColors.AccentOrange
                        )
                        Column {
                            Text(
                                text = "Đang kiểm tra bản mới trên GitHub...",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = VeloColors.TextPrimary
                            )
                            Text(
                                text = "Phiên bản hiện tại: v${BuildConfig.VERSION_NAME}",
                                fontSize = 12.sp,
                                color = VeloColors.TextSecondary
                            )
                        }
                    }
                }

                is UpdateUiState.UpToDate -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(VeloColors.SuccessBg)
                            .padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = VeloColors.SuccessGreen,
                            modifier = Modifier.size(26.dp)
                        )
                        Column {
                            Text(
                                text = "Bạn đang dùng bản mới nhất!",
                                fontSize = 14.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = VeloColors.SuccessGreen
                            )
                            Text(
                                text = "Phiên bản hiện tại: v${updateState.currentVersion}",
                                fontSize = 12.sp,
                                color = VeloColors.TextPrimary
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .clip(CircleShape)
                            .background(VeloColors.Charcoal)
                            .clickable { onCheckAgain() },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "KIỂM TRA LẠI",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                is UpdateUiState.UpdateAvailable -> {
                    val release = updateState.release
                    ReleaseSummaryBox(release = release)
                    Spacer(modifier = Modifier.height(18.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .clip(CircleShape)
                            .background(VeloColors.AccentOrange)
                            .clickable { onStartDownload(release) },
                        contentAlignment = Alignment.Center
                    ) {
                        val sizeText = AppUpdateManager.formatBytes(release.apkSizeBytes)
                        val label = if (sizeText.isNotEmpty()) {
                            "TẢI & CÀI ĐẶT NGAY ($sizeText)"
                        } else {
                            "TẢI & CÀI ĐẶT NGAY"
                        }
                        Text(
                            text = label,
                            color = Color.White,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                is UpdateUiState.Downloading -> {
                    val release = updateState.release
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(VeloColors.CardLight)
                            .padding(18.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Đang tải VeloTrans v${release.versionName}",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = VeloColors.TextPrimary
                            )
                            Text(
                                text = "${updateState.progressPercent}%",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = VeloColors.AccentOrange
                            )
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        LinearProgressIndicator(
                            progress = { updateState.progressPercent / 100f },
                            color = VeloColors.AccentOrange,
                            trackColor = Color.White,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(CircleShape)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        val dlText = AppUpdateManager.formatBytes(updateState.downloadedBytes)
                        val totText = AppUpdateManager.formatBytes(updateState.totalBytes)
                        Text(
                            text = if (totText.isNotEmpty()) "$dlText / $totText" else "Đang tải file APK...",
                            fontSize = 12.sp,
                            color = VeloColors.TextSecondary
                        )
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clip(CircleShape)
                            .background(VeloColors.CardLight)
                            .clickable { onCancelDownload() },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "HỦY TẢI",
                            color = VeloColors.TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                is UpdateUiState.ReadyToInstall -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(VeloColors.SuccessBg)
                            .padding(18.dp)
                    ) {
                        Text(
                            text = "Đã tải xong VeloTrans v${updateState.release.versionName}!",
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = VeloColors.SuccessGreen
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (updateState.needsInstallPermission) {
                                "Vui lòng bật quyền 'Cho phép cài đặt ứng dụng không xác định' cho VeloTrans, sau đó quay lại để cài đặt trực tiếp."
                            } else {
                                "Chạm nút bên dưới để cài đặt đè trực tiếp không mất dữ liệu."
                            },
                            fontSize = 12.sp,
                            color = VeloColors.TextPrimary
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .clip(CircleShape)
                            .background(VeloColors.Charcoal)
                            .clickable { onInstallNow() },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (updateState.needsInstallPermission) {
                                "CẤP QUYỀN & CÀI ĐẶT"
                            } else {
                                "CÀI ĐẶT NGAY"
                            },
                            color = Color.White,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                is UpdateUiState.Error -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(22.dp))
                            .background(VeloColors.DangerBg)
                            .padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = VeloColors.DangerRed,
                            modifier = Modifier.size(24.dp)
                        )
                        Text(
                            text = updateState.message,
                            fontSize = 13.sp,
                            color = VeloColors.DangerRed,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp)
                            .clip(CircleShape)
                            .background(VeloColors.Charcoal)
                            .clickable { onCheckAgain() },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "THỬ LẠI",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReleaseSummaryBox(release: ReleaseInfo) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(VeloColors.CardLight)
            .padding(16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(VeloColors.Charcoal)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "v${BuildConfig.VERSION_NAME} → v${release.versionName}",
                    color = Color.White,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            if (release.publishedAt.isNotBlank()) {
                Text(
                    text = release.publishedAt,
                    fontSize = 11.5.sp,
                    color = VeloColors.TextSecondary
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = release.title,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = VeloColors.TextPrimary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(120.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text(
                text = release.changelog,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = VeloColors.TextSecondary
            )
        }
    }
}
