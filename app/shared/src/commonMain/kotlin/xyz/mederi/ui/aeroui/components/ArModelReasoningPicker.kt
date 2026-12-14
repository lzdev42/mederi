package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Check
import compose.icons.feathericons.ChevronRight
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_popup_model_reasoning_hint
import mederi.app.shared.generated.resources.ar_popup_no_reasoning
import mederi.app.shared.generated.resources.ar_popup_reasoning_title
import mederi.app.shared.generated.resources.ar_popup_select_model
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.core.contract.models.ReasoningMenu
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 模型 + 推理档位合并选择器（双列）。
 *
 * 设计口径（用户 2026-12-14 确认）：
 * - 左列：启用模型按供应商分组（组头 = 供应商名 + 模型数），行内显示模型名 + 选中/展开指示。
 * - 右列：当前预览模型的推理档位（标题 + 模型名 + 档位列表），点档位 = 模型与该档位一起应用并关闭。
 * - 点模型行只切换右列预览、不关闭；模型无可用档位时右列显示「该模型不支持推理」，
 *   点该模型直接应用模型（reasoning = null）并关闭。
 *
 * 数据来源全部是真实配置：
 * - [models] = 已连接供应商的启用模型（[ModelOption.provider] 为供应商 ID）。
 * - [reasoningMenus] = 模型 ID → 该模型可用档位（由 [ReasoningMenu.derive] 依供应商参数 + 模型勾选推导，
 *   由宿主统一计算，本组件不重复推导，避免两处口径分叉）。
 *
 * 所有档位值都是契约档位名（NONE/LOW/MEDIUM/HIGH/MAX...），显示经 [arReasoningDisplayLabel] 本地化。
 */
@Composable
fun ArModelReasoningPicker(
    isOpen: Boolean,
    currentModel: String,
    currentReasoning: String,
    reasoningMenus: Map<String, List<String>>,
    onConfirm: (modelId: String, reasoning: String?) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    models: List<ModelOption> = emptyList(),
    /** 供应商 ID → 显示名映射（真路径 provider 为 ID）；缺失时回落分组键本身。 */
    providerNames: Map<String, String> = emptyMap(),
) {
    val colors = LocalArColors.current
    val enabledModels = remember(models) { models.filter { it.isEnabled } }
    val groups = remember(enabledModels) { enabledModels.groupBy { it.provider } }
    val selectedModel = remember(enabledModels, currentModel) {
        enabledModels.firstOrNull {
            it.id == currentModel || it.providerModelId == currentModel || it.name == currentModel
        }
    }
    // 预览模型：打开时默认当前模型（解析不到则退首个），点模型行只切换它
    var previewModelId by remember(isOpen, enabledModels) {
        mutableStateOf(selectedModel?.id ?: enabledModels.firstOrNull()?.id)
    }
    val previewModel = enabledModels.firstOrNull { it.id == previewModelId } ?: selectedModel
    val previewMenu = previewModel?.let { reasoningMenus[it.id] }.orEmpty()
    val previewLevel = remember(previewModel, previewMenu, currentReasoning) {
        val isCurrent = previewModel != null && previewModel.id == selectedModel?.id
        val fromCurrent = if (isCurrent) previewMenu.firstOrNull { it.equals(currentReasoning, ignoreCase = true) } else null
        fromCurrent ?: ReasoningMenu.resolve(null, previewMenu)
    }

    DropdownMenu(
        expanded = isOpen,
        onDismissRequest = onClose,
        offset = DpOffset(0.dp, 6.dp),
        modifier = modifier.background(colors.bgSurfaceStrong),
        shape = RoundedCornerShape(12.dp),
        containerColor = colors.bgSurfaceStrong,
        tonalElevation = 0.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, colors.borderStrong),
    ) {
        Row(modifier = Modifier.heightIn(max = 360.dp)) {
            // ── 左列：模型（按供应商分组）──
            Column(
                modifier = Modifier
                    .width(268.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(6.dp),
            ) {
                Text(
                    text = stringResource(Res.string.ar_popup_select_model),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textMuted,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                )
                groups.entries.forEachIndexed { index, (providerId, groupModels) ->
                    if (index > 0) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                                .height(1.dp)
                                .background(colors.borderSubtle),
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp)
                            .padding(top = 6.dp, bottom = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = providerNames[providerId] ?: providerId,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = groupModels.size.toString(),
                            fontSize = 9.5.sp,
                            color = colors.textMuted.copy(alpha = 0.6f),
                        )
                    }
                    groupModels.forEach { model ->
                        val isCurrent = model.id == selectedModel?.id
                        val isPreview = model.id == previewModel?.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isPreview) colors.accentTint else Color.Transparent)
                                .clickable {
                                    val menu = reasoningMenus[model.id].orEmpty()
                                    if (menu.isEmpty()) {
                                        // 无推理档位的模型：直接应用模型本身
                                        onClose()
                                        onConfirm(model.id, null)
                                    } else {
                                        previewModelId = model.id
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = model.name,
                                fontSize = 11.5.sp,
                                color = if (isPreview || isCurrent) colors.textPrimary else colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            when {
                                isCurrent -> Icon(
                                    imageVector = FeatherIcons.Check,
                                    contentDescription = null,
                                    tint = colors.accentStrong,
                                    modifier = Modifier.size(12.dp),
                                )
                                isPreview -> Icon(
                                    imageVector = FeatherIcons.ChevronRight,
                                    contentDescription = null,
                                    tint = colors.accentStrong,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                        }
                    }
                }
            }

            // 列间分隔
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .heightIn(min = 200.dp)
                    .background(colors.borderSubtle),
            )

            // ── 右列：该模型的推理档位 ──
            Column(
                modifier = Modifier
                    .width(184.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(6.dp),
            ) {
                Text(
                    text = stringResource(Res.string.ar_popup_reasoning_title),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textMuted,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp),
                )
                if (previewModel != null) {
                    Text(
                        text = previewModel.name,
                        fontSize = 9.5.sp,
                        color = colors.textMuted.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 6.dp).padding(bottom = 6.dp),
                    )
                }
                if (previewMenu.isEmpty()) {
                    Text(
                        text = stringResource(Res.string.ar_popup_no_reasoning),
                        fontSize = 11.sp,
                        color = colors.textMuted,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                } else {
                    previewMenu.forEach { level ->
                        val isSelected = level.equals(previewLevel, ignoreCase = true)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) colors.accentTint else Color.Transparent)
                                .clickable {
                                    val model = previewModel ?: return@clickable
                                    onClose()
                                    onConfirm(model.id, level)
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = arReasoningDisplayLabel(level),
                                fontSize = 11.5.sp,
                                color = if (isSelected) colors.textPrimary else colors.textSecondary,
                                modifier = Modifier.weight(1f),
                            )
                            if (isSelected) {
                                Icon(
                                    imageVector = FeatherIcons.Check,
                                    contentDescription = null,
                                    tint = colors.accentStrong,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                        }
                    }
                }
                Text(
                    text = stringResource(Res.string.ar_popup_model_reasoning_hint),
                    fontSize = 9.sp,
                    color = colors.textMuted.copy(alpha = 0.8f),
                    modifier = Modifier
                        .padding(horizontal = 6.dp)
                        .padding(top = 8.dp, bottom = 2.dp),
                )
            }
        }
    }
}
