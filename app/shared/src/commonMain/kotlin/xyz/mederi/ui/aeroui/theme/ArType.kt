package xyz.mederi.ui.aeroui.theme

import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

/**
 * ArUI 对话流字阶（唯一真理源）。
 *
 * 档位照抄 Claude 网页版 claude.ai 的排版变量（caption 12 / footnote 13 / body 14 / prose 15），
 * 正文行高按 Claude 对中日韩语言的规则取字号 × 1.6 = 24；代码字号沿用 Claude 行内代码的 0.9em。
 * 加宽后的对话列宽（文字列 768dp）同源：Claude 的 `--transcript-width` = 48rem = 768px。
 *
 * 对话流里的文字只允许用这几档，禁止再写裸字号：
 * - 正文（模型回复、用户消息、AI 写的长文本）= [Prose]
 * - 卡片标题、过程块标题、选项条目 = [Body]
 * - 工具行 / 推理行 / 说明与状态小字 = [Footnote]
 * - 元信息（时间、数量、版本号、工具名）= [Caption]
 */
object ArType {
    /** 元信息、数量、版本号等最小说明（Claude caption） */
    val Caption: TextUnit = 12.sp

    /** 工具行、推理行、说明与状态小字（Claude footnote） */
    val Footnote: TextUnit = 13.sp

    /** 卡片标题、过程块标题、选项条目（Claude body） */
    val Body: TextUnit = 14.sp

    /** 正文：模型回复、用户消息、AI 写的长文本（Claude prose） */
    val Prose: TextUnit = 15.sp

    /** 正文行高：15 × 1.6（Claude 对中日韩语言的行高规则） */
    val ProseLineHeight: TextUnit = 24.sp

    /** 代码字号：正文 × 0.9（Claude 行内代码同为 0.9em） */
    val Code: TextUnit = 13.5.sp
}
