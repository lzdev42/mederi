package xyz.mederi.infrastructure.koog

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.agents.core.tools.ToolParameterDescriptor
import ai.koog.agents.core.tools.ToolParameterType
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

private const val MAX_DIAGNOSTIC_FIELDS = 32

@OptIn(ExperimentalSerializationApi::class)
private val strictToolJson = Json {
    isLenient = false
    allowTrailingComma = false
    allowSpecialFloatingPointValues = false
}

internal enum class JsonRecordKind(val label: String) {
    SENT_TOOL_ARGUMENTS("send / tool arguments"),
    RECEIVED_TOOL_ARGUMENTS("receive / tool arguments"),
    RESPONSE_BODY("receive / response body"),
    SSE_EVENT("receive / SSE event"),
}

internal class JsonRecordException(
    message: String,
    val record: String,
    val kind: JsonRecordKind,
    val syntaxLocation: JsonSyntaxLocation? = null,
    val exactSyntaxDetail: String? = null,
    val redactedSyntaxDetail: String? = null,
) : SerializationException(message)

/**
 * 单行问题描述（仿 Foundation 的 "Unexpected character ',' around line 1, column 99."）。
 * exact=true 给模型反馈（显示具体字符）；false 给用户报告（字符只给码位，不泄值）。
 */
internal fun JsonRecordException.briefProblem(exact: Boolean): String {
    val detail = if (exact) exactSyntaxDetail else redactedSyntaxDetail
    val loc = syntaxLocation
    return when {
        detail != null && loc != null -> "$detail at line ${loc.line}, column ${loc.column}"
        detail != null -> detail
        else -> message?.takeIf { it.isNotBlank() } ?: "invalid JSON arguments"
    }
}

/** 首次坏参数即放弃重试：作为该次调用的工具结果回喂模型，要求它改用文字向用户说明。 */
internal fun formatMalformedToolArgumentsNotice(toolName: String, exception: JsonRecordException): String =
    buildString {
        appendLine("[Harness notice — not a message from the user]")
        appendLine("This is an automatic notice from the harness, not a message from the user.")
        appendLine("Your '$toolName' call arguments were invalid JSON (${exception.briefProblem(exact = true)}) and were not executed.")
        appendLine("Do not call '$toolName' again in this turn.")
        append("Instead, reply to the user with a normal text message: say briefly what you could not do, and ask the user to answer in the next message.")
    }

internal sealed interface InboundToolArgumentsResult {
    data class Valid(val arguments: String) : InboundToolArgumentsResult
    data class Invalid(val aiFeedback: String, val fatalException: JsonRecordException) : InboundToolArgumentsResult
}

internal data class JsonSyntaxLocation(val offset: Int, val line: Int, val column: Int)

internal data class JsonScanIssue(
    val categoryReason: String,
    val exactReason: String,
    val redactedReason: String,
    val location: JsonSyntaxLocation,
)

internal data class JsonScanOutcome(
    val fields: Set<String>,
    val truncated: Boolean,
    val issue: JsonScanIssue?,
)

private fun ToolDescriptor?.argumentFieldNames(): Set<String> = buildSet {
    fun collect(type: ToolParameterType) {
        when (type) {
            is ToolParameterType.Object -> type.properties.forEach {
                add(it.name)
                collect(it.type)
            }
            is ToolParameterType.List -> collect(type.itemsType)
            is ToolParameterType.AnyOf -> type.types.forEach { collect(it.type) }
            else -> Unit
        }
    }
    if (this@argumentFieldNames != null) {
        (requiredParameters + optionalParameters).forEach {
            add(it.name)
            collect(it.type)
        }
    }
}

/** 严格校验工具调用参数必须是单个完整 JSON 对象，不改写原始字节。 */
internal fun requireToolCallArguments(
    arguments: String?,
    descriptor: ToolDescriptor? = null,
    kind: JsonRecordKind = JsonRecordKind.RECEIVED_TOOL_ARGUMENTS,
): String {
    fun fail(reason: String): Nothing =
        throw jsonRecordException(reason, kind, arguments, descriptor.argumentFieldNames())

    if (arguments == null) fail("Missing JSON arguments for tool")
    val outcome = JsonSyntaxScanner(arguments, descriptor.argumentFieldNames(), requireObject = true).scan()
    if (outcome.issue != null) fail(outcome.issue.categoryReason)

    val element = try {
        strictToolJson.parseToJsonElement(arguments)
    } catch (_: SerializationException) {
        fail("Invalid JSON arguments for tool")
    }
    if (element !is JsonObject) fail("JSON arguments for tool must be an object")
    return arguments
}

/**
 * 仅对入站工具参数做两类无歧义修复后做严格校验：
 * 1) 纯 JSON 符号笔误（字符串内非法转义、未转义控制字符、尾随多余逗号）；
 * 2) Schema 明确声明的类型外壳错误（字符串化 Object/List、字符串化 Int/Float/Boolean）。
 * 不填缺省字段、不猜测未知键、不转换枚举。
 */
internal fun prepareInboundToolArguments(
    toolName: String,
    arguments: String?,
    descriptor: ToolDescriptor? = null,
): InboundToolArgumentsResult {
    if (arguments == null) {
        val ex = jsonRecordException(
            "Missing JSON arguments for tool",
            JsonRecordKind.RECEIVED_TOOL_ARGUMENTS,
            null,
            descriptor.argumentFieldNames(),
        )
        return InboundToolArgumentsResult.Invalid(
            aiFeedback = "Tool '$toolName' received null arguments. Provide a valid JSON object matching the tool schema.",
            fatalException = ex,
        )
    }

    // 快速路径：原本就严格合法且无 schema 类型错
    val directValid = tryStrictNormalizeIfNeeded(arguments, descriptor)
    if (directValid != null) return InboundToolArgumentsResult.Valid(directValid)

    // 第 1 类：纯符号笔误修复（先处理根外层双层编码字符串，再修转义/控制字符/尾随逗号）
    val unwrappedRoot = unwrapRootJsonString(arguments) ?: arguments
    val symbolFixed = repairJsonSymbolTypos(unwrappedRoot)
    val repaired = tryStrictNormalizeIfNeeded(symbolFixed, descriptor)
    if (repaired != null) return InboundToolArgumentsResult.Valid(repaired)

    val ex = jsonRecordException(
        determineCategoryReason(arguments),
        JsonRecordKind.RECEIVED_TOOL_ARGUMENTS,
        arguments,
        descriptor.argumentFieldNames(),
    )
    return InboundToolArgumentsResult.Invalid(
        aiFeedback = formatToolJsonErrorForModel(toolName, arguments, descriptor),
        fatalException = ex,
    )
}

private fun tryStrictNormalizeIfNeeded(candidate: String, descriptor: ToolDescriptor?): String? {
    val unwrapped = unwrapRootJsonString(candidate) ?: candidate
    val element = runCatching { strictToolJson.parseToJsonElement(unwrapped) }.getOrNull() ?: return null
    if (element !is JsonObject) return null
    if (descriptor == null) return unwrapped
    val (coerced, changed) = coerceObjectByDescriptor(element, descriptor)
    return if (changed) strictToolJson.encodeToString(JsonObject.serializer(), coerced) else unwrapped
}

private fun unwrapRootJsonString(raw: String): String? {
    val parsed = runCatching { strictToolJson.parseToJsonElement(raw) }.getOrNull() as? JsonPrimitive ?: return null
    if (!parsed.isString) return null
    val inner = parsed.content
    return inner.takeIf { it.trimStart().startsWith('{') }
}

/** 仅修复纯符号笔误：非法转义（如 \|）、字符串内未转义控制字符、对象/数组尾随逗号。 */
internal fun repairJsonSymbolTypos(raw: String): String {
    val out = StringBuilder(raw.length + 16)
    var inString = false
    var escaping = false
    var i = 0
    while (i < raw.length) {
        val ch = raw[i]
        if (inString) {
            if (escaping) {
                when (ch) {
                    '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> out.append('\\').append(ch)
                    'u' -> {
                        val hasFourHex = i + 4 < raw.length &&
                            (1..4).all { d -> raw[i + d].isHexDigit() }
                        if (hasFourHex) {
                            out.append("\\u")
                        } else {
                            out.append("\\\\u")
                        }
                    }
                    else -> out.append("\\\\").append(ch)
                }
                escaping = false
                i++
                continue
            }
            when {
                ch == '\\' -> {
                    if (i == raw.lastIndex) out.append('\\') else escaping = true
                }
                ch == '"' -> {
                    out.append('"')
                    inString = false
                }
                ch == '\n' -> out.append("\\n")
                ch == '\r' -> out.append("\\r")
                ch == '\t' -> out.append("\\t")
                ch.code < 0x20 -> out.append("\\u").append(ch.code.toString(16).padStart(4, '0'))
                else -> out.append(ch)
            }
        } else {
            when (ch) {
                '"' -> {
                    out.append('"')
                    inString = true
                }
                ',' -> {
                    var j = i + 1
                    while (j < raw.length && raw[j].isJsonWhitespace()) j++
                    if (j < raw.length && (raw[j] == '}' || raw[j] == ']')) {
                        // skip trailing comma
                    } else {
                        out.append(',')
                    }
                }
                else -> out.append(ch)
            }
        }
        i++
    }
    return out.toString()
}

private fun coerceObjectByDescriptor(obj: JsonObject, descriptor: ToolDescriptor): Pair<JsonObject, Boolean> {
    val params = (descriptor.requiredParameters + descriptor.optionalParameters).associateBy(ToolParameterDescriptor::name)
    return coerceObjectProperties(obj, params)
}

private fun coerceObjectProperties(
    obj: JsonObject,
    params: Map<String, ToolParameterDescriptor>,
): Pair<JsonObject, Boolean> {
    var anyChanged = false
    val result = LinkedHashMap<String, JsonElement>(obj.size)
    for ((key, value) in obj) {
        val param = params[key]
        if (param == null) {
            result[key] = value
        } else {
            val (coerced, changed) = coerceElement(value, param.type)
            if (changed) anyChanged = true
            result[key] = coerced
        }
    }
    return (if (anyChanged) JsonObject(result) else obj) to anyChanged
}

private fun coerceElement(element: JsonElement, type: ToolParameterType): Pair<JsonElement, Boolean> = when (type) {
    is ToolParameterType.Object -> coerceObjectValue(element, type)
    is ToolParameterType.List -> coerceListValue(element, type)
    is ToolParameterType.Integer -> coerceIntegerValue(element)
    is ToolParameterType.Float -> coerceFloatValue(element)
    is ToolParameterType.Boolean -> coerceBooleanValue(element)
    is ToolParameterType.AnyOf -> coerceAnyOfValue(element, type)
    else -> element to false
}

private fun coerceObjectValue(element: JsonElement, type: ToolParameterType.Object): Pair<JsonElement, Boolean> {
    val propMap = type.properties.associateBy(ToolParameterDescriptor::name)
    return when (element) {
        is JsonObject -> coerceObjectProperties(element, propMap)
        is JsonPrimitive -> {
            if (!element.isString) return element to false
            val parsed = parseNestedJsonElement(element.content) as? JsonObject ?: return element to false
            val (nested, _) = coerceObjectProperties(parsed, propMap)
            nested to true
        }
        else -> element to false
    }
}

private fun coerceListValue(element: JsonElement, type: ToolParameterType.List): Pair<JsonElement, Boolean> {
    fun coerceItems(arr: JsonArray): Pair<JsonArray, Boolean> {
        var changed = false
        val items = arr.map { item ->
            val (c, itemChanged) = coerceElement(item, type.itemsType)
            if (itemChanged) changed = true
            c
        }
        return (if (changed) JsonArray(items) else arr) to changed
    }

    return when (element) {
        is JsonArray -> coerceItems(element)
        is JsonPrimitive -> {
            if (!element.isString) return element to false
            val parsed = parseNestedJsonElement(element.content) as? JsonArray ?: return element to false
            val (nested, _) = coerceItems(parsed)
            nested to true
        }
        else -> element to false
    }
}

private fun coerceIntegerValue(element: JsonElement): Pair<JsonElement, Boolean> {
    val prim = element as? JsonPrimitive ?: return element to false
    if (!prim.isString) return element to false
    val trimmed = prim.content.trim()
    if (!STRICT_INT_REGEX.matches(trimmed)) return element to false
    val parsed = trimmed.toLongOrNull() ?: return element to false
    return JsonPrimitive(parsed) to true
}

private fun coerceFloatValue(element: JsonElement): Pair<JsonElement, Boolean> {
    val prim = element as? JsonPrimitive ?: return element to false
    if (!prim.isString) return element to false
    val trimmed = prim.content.trim()
    if (trimmed.equals("NaN", ignoreCase = true) || trimmed.equals("Infinity", ignoreCase = true) ||
        trimmed.equals("-Infinity", ignoreCase = true) || trimmed.equals("+Infinity", ignoreCase = true)
    ) {
        return element to false
    }
    val parsed = trimmed.toDoubleOrNull()?.takeIf { it.isFinite() } ?: return element to false
    return JsonPrimitive(parsed) to true
}

private fun coerceBooleanValue(element: JsonElement): Pair<JsonElement, Boolean> {
    val prim = element as? JsonPrimitive ?: return element to false
    if (!prim.isString) return element to false
    val parsed = prim.content.trim().let {
        when (it) {
            "true" -> true
            "false" -> false
            else -> null
        }
    } ?: return element to false
    return JsonPrimitive(parsed) to true
}

private fun coerceAnyOfValue(element: JsonElement, type: ToolParameterType.AnyOf): Pair<JsonElement, Boolean> {
    // 若 String 本身就是合法分支，不强行拆解字符串；结构化容器（Object/Array）继续按对应分支递归。
    if (element is JsonObject) {
        for (variant in type.types) {
            if (variant.type is ToolParameterType.Object) {
                val (c, changed) = coerceObjectValue(element, variant.type as ToolParameterType.Object)
                if (changed) return c to true
            }
        }
        return element to false
    }
    if (element is JsonArray) {
        for (variant in type.types) {
            if (variant.type is ToolParameterType.List) {
                val (c, changed) = coerceListValue(element, variant.type as ToolParameterType.List)
                if (changed) return c to true
            }
        }
        return element to false
    }
    if (element is JsonPrimitive && element.isString && type.types.none { it.type is ToolParameterType.String }) {
        for (variant in type.types) {
            val (c, changed) = coerceElement(element, variant.type)
            if (changed) return c to true
        }
    }
    return element to false
}

private fun parseNestedJsonElement(raw: String): JsonElement? {
    val trimmed = raw.trim()
    if (!trimmed.startsWith('{') && !trimmed.startsWith('[')) return null
    return runCatching { strictToolJson.parseToJsonElement(trimmed) }.getOrNull()
        ?: runCatching { strictToolJson.parseToJsonElement(repairJsonSymbolTypos(trimmed)) }.getOrNull()
}

private fun determineCategoryReason(arguments: String): String {
    val issue = JsonSyntaxScanner(arguments, emptySet(), requireObject = true).scan().issue
    return issue?.categoryReason ?: "Invalid JSON arguments for tool"
}

/** 对外诊断异常（脱敏：不保留参数值、调用 ID、未知字段名或源码片段）。 */
internal fun jsonRecordException(
    message: String,
    kind: JsonRecordKind,
    json: String?,
    knownFields: Set<String>,
): JsonRecordException {
    val requireObject = kind == JsonRecordKind.SENT_TOOL_ARGUMENTS || kind == JsonRecordKind.RECEIVED_TOOL_ARGUMENTS
    val outcome = if (json != null) {
        JsonSyntaxScanner(json, knownFields, requireObject = requireObject).scan()
    } else {
        JsonScanOutcome(emptySet(), truncated = false, issue = null)
    }
    val issue = outcome.issue
    val details = buildString {
        appendLine("JSON record: ${kind.label}")
        append("Fields: ")
        append(outcome.fields.joinToString().ifEmpty { "(none read)" })
        if (outcome.issue != null || outcome.truncated) append(" (incomplete)")
        issue?.let {
            appendLine()
            append("JSON syntax location: line ${it.location.line}, column ${it.location.column}")
            appendLine()
            append("Syntax detail: ${it.redactedReason}")
        }
    }
    return JsonRecordException(
        message = message,
        record = details,
        kind = kind,
        syntaxLocation = issue?.location,
        exactSyntaxDetail = issue?.exactReason,
        redactedSyntaxDetail = issue?.redactedReason,
    )
}

/** 回喂给模型自纠的精简诊断（工具名、精确行列号、错误原因与修复指令，不落参数值本身）。 */
internal fun formatToolJsonErrorForModel(
    toolName: String,
    json: String,
    descriptor: ToolDescriptor? = null,
): String {
    val outcome = JsonSyntaxScanner(json, descriptor.argumentFieldNames(), requireObject = true).scan()
    val issue = outcome.issue ?: fallbackSerializationIssue(json)
    val loc = issue.location
    return buildString {
        appendLine("Invalid JSON arguments for tool '$toolName'.")
        appendLine("Location: line ${loc.line}, column ${loc.column} (offset ${loc.offset}). Cause: ${issue.exactReason}")
        append("Fix the JSON syntax and retry the '$toolName' call with valid RFC 8259 JSON.")
    }
}

private fun fallbackSerializationIssue(json: String): JsonScanIssue {
    val failure = runCatching { strictToolJson.parseToJsonElement(json) }.exceptionOrNull()
    val msg = failure?.message?.lineSequence()?.firstOrNull() ?: "Invalid JSON syntax"
    return JsonScanIssue(
        categoryReason = "Invalid JSON arguments for tool",
        exactReason = msg,
        redactedReason = "JSON syntax error",
        location = JsonSyntaxLocation(0, 1, 1),
    )
}

/**
 * 纯 Kotlin RFC 8259 词法/结构扫描器：
 * - 严格按 JSON 语法校验并精确定位首个语法错误字符的 line/column/offset；
 * - 收集已读字段名（用于脱敏诊断）。
 */
private class JsonSyntaxScanner(
    private val input: String,
    private val knownFields: Set<String>,
    private val requireObject: Boolean,
) {
    private val fields = linkedSetOf<String>()
    private var truncated = false
    private var pos = 0
    private var line = 1
    private var column = 1

    fun scan(): JsonScanOutcome {
        return try {
            skipWhitespace()
            if (isEof()) {
                return finish(
                    issueAtCurrent(
                        category = if (requireObject) "JSON arguments for tool must be an object" else "Invalid JSON",
                        exact = "Empty JSON input; expected '{'",
                        redacted = "empty JSON input",
                    )
                )
            }
            if (requireObject && peek() != '{') {
                return finish(
                    unexpectedCharIssue(expected = "'{' (JSON object)")
                )
            }
            parseValue()
            skipWhitespace()
            if (!isEof()) {
                return finish(
                    issueAtCurrent(
                        category = if (requireObject) "Trailing content in JSON arguments for tool" else "Trailing content in JSON",
                        exact = "Unexpected trailing character ${describeChar(peek())} after root JSON value",
                        redacted = "trailing content after root JSON value (${describeCharRedacted(peek())})",
                    )
                )
            }
            finish(null)
        } catch (err: ScanStopException) {
            finish(err.issue)
        }
    }

    private fun finish(issue: JsonScanIssue?): JsonScanOutcome =
        JsonScanOutcome(fields = fields.toSet(), truncated = truncated, issue = issue)

    private fun parseValue() {
        skipWhitespace()
        if (isEof()) throw ScanStopException(incompleteIssue("a JSON value"))
        when (peek()) {
            '{' -> parseObject()
            '[' -> parseArray()
            '"' -> parseString()
            't' -> parseLiteral("true")
            'f' -> parseLiteral("false")
            'n' -> parseLiteral("null")
            '-', in '0'..'9' -> parseNumber()
            else -> throw ScanStopException(unexpectedCharIssue("a JSON value"))
        }
    }

    private fun parseObject() {
        advance() // '{'
        skipWhitespace()
        if (isEof()) throw ScanStopException(incompleteIssue("property name or '}'"))
        if (peek() == '}') {
            advance()
            return
        }
        while (true) {
            skipWhitespace()
            if (isEof()) throw ScanStopException(incompleteIssue("property name '\"'"))
            if (peek() != '"') throw ScanStopException(unexpectedCharIssue("property name '\"'"))
            val name = parseString()
            recordField(name)
            skipWhitespace()
            if (isEof()) throw ScanStopException(incompleteIssue("':'"))
            if (peek() != ':') throw ScanStopException(unexpectedCharIssue("':'"))
            advance()
            parseValue()
            skipWhitespace()
            if (isEof()) throw ScanStopException(incompleteIssue("',' or '}'"))
            when (peek()) {
                ',' -> advance()
                '}' -> {
                    advance()
                    return
                }
                else -> throw ScanStopException(unexpectedCharIssue("',' or '}'"))
            }
        }
    }

    private fun parseArray() {
        advance() // '['
        skipWhitespace()
        if (isEof()) throw ScanStopException(incompleteIssue("array element or ']'"))
        if (peek() == ']') {
            advance()
            return
        }
        while (true) {
            parseValue()
            skipWhitespace()
            if (isEof()) throw ScanStopException(incompleteIssue("',' or ']'"))
            when (peek()) {
                ',' -> advance()
                ']' -> {
                    advance()
                    return
                }
                else -> throw ScanStopException(unexpectedCharIssue("',' or ']'"))
            }
        }
    }

    private fun parseString(): String {
        advance() // opening '"'
        val sb = StringBuilder()
        while (true) {
            if (isEof()) throw ScanStopException(incompleteIssue("closing '\"' of string"))
            val ch = peek()
            when {
                ch == '"' -> {
                    advance()
                    return sb.toString()
                }
                ch == '\\' -> {
                    advance()
                    if (isEof()) throw ScanStopException(incompleteIssue("escape character after '\\'"))
                    val esc = peek()
                    when (esc) {
                        '"', '\\', '/' -> {
                            sb.append(esc)
                            advance()
                        }
                        'b' -> {
                            sb.append('\b')
                            advance()
                        }
                        'f' -> {
                            sb.append('\u000C')
                            advance()
                        }
                        'n' -> {
                            sb.append('\n')
                            advance()
                        }
                        'r' -> {
                            sb.append('\r')
                            advance()
                        }
                        't' -> {
                            sb.append('\t')
                            advance()
                        }
                        'u' -> {
                            advance()
                            var code = 0
                            repeat(4) {
                                if (isEof()) throw ScanStopException(incompleteIssue("4 hex digits in '\\uXXXX' escape"))
                                val hx = peek()
                                if (!hx.isHexDigit()) {
                                    throw ScanStopException(
                                        issueAtCurrent(
                                            category = "Invalid JSON arguments for tool",
                                            exact = "Invalid hex digit ${describeChar(hx)} in '\\uXXXX' escape",
                                            redacted = "invalid unicode escape (${describeCharRedacted(hx)})",
                                        )
                                    )
                                }
                                code = (code shl 4) or hx.hexValue()
                                advance()
                            }
                            sb.append(code.toChar())
                        }
                        else -> throw ScanStopException(
                            issueAtCurrent(
                                category = "Invalid JSON arguments for tool",
                                exact = "Invalid JSON escape sequence '\\$esc' (${codePointLabel(esc)}). Valid escapes are \\\", \\\\, \\/, \\b, \\f, \\n, \\r, \\t, \\uXXXX; write '\\\\$esc' for a literal backslash.",
                                redacted = "invalid escape sequence (${describeCharRedacted(esc)})",
                            )
                        )
                    }
                }
                ch.code < 0x20 -> throw ScanStopException(
                    issueAtCurrent(
                        category = "Invalid JSON arguments for tool",
                        exact = "Unescaped control character ${describeChar(ch)} inside JSON string",
                        redacted = "unescaped control character (${codePointLabel(ch)}) inside string",
                    )
                )
                else -> {
                    sb.append(ch)
                    advance()
                }
            }
        }
    }

    private fun parseLiteral(expected: String) {
        for (idx in expected.indices) {
            if (isEof()) throw ScanStopException(incompleteIssue("'$expected'"))
            if (peek() != expected[idx]) throw ScanStopException(unexpectedCharIssue("'$expected'"))
            advance()
        }
    }

    private fun parseNumber() {
        if (peek() == '-') {
            advance()
            if (isEof()) throw ScanStopException(incompleteIssue("digit after '-'"))
        }
        when {
            peek() == '0' -> {
                advance()
                if (!isEof() && peek() in '0'..'9') {
                    throw ScanStopException(
                        issueAtCurrent(
                            category = "Invalid JSON arguments for tool",
                            exact = "Leading zero in JSON number before ${describeChar(peek())}",
                            redacted = "leading zero in number",
                        )
                    )
                }
            }
            peek() in '1'..'9' -> {
                while (!isEof() && peek() in '0'..'9') advance()
            }
            else -> throw ScanStopException(unexpectedCharIssue("digit 0-9"))
        }
        if (!isEof() && peek() == '.') {
            advance()
            if (isEof()) throw ScanStopException(incompleteIssue("digit after '.' in number"))
            if (peek() !in '0'..'9') throw ScanStopException(unexpectedCharIssue("digit after '.'"))
            while (!isEof() && peek() in '0'..'9') advance()
        }
        if (!isEof() && (peek() == 'e' || peek() == 'E')) {
            advance()
            if (!isEof() && (peek() == '+' || peek() == '-')) advance()
            if (isEof()) throw ScanStopException(incompleteIssue("exponent digit"))
            if (peek() !in '0'..'9') throw ScanStopException(unexpectedCharIssue("exponent digit"))
            while (!isEof() && peek() in '0'..'9') advance()
        }
    }

    private fun recordField(name: String) {
        val field = name.takeIf(knownFields::contains) ?: "<unknown field>"
        if (field !in fields && fields.size == MAX_DIAGNOSTIC_FIELDS) {
            truncated = true
        } else {
            fields.add(field)
        }
    }

    private fun skipWhitespace() {
        while (!isEof() && peek().isJsonWhitespace()) advance()
    }

    private fun isEof(): Boolean = pos >= input.length
    private fun peek(): Char = input[pos]

    private fun advance() {
        val ch = input[pos++]
        if (ch == '\n') {
            line++
            column = 1
        } else {
            column++
        }
    }

    private fun currentLocation() = JsonSyntaxLocation(pos, line, column)

    private fun issueAtCurrent(category: String, exact: String, redacted: String) = JsonScanIssue(
        categoryReason = category,
        exactReason = exact,
        redactedReason = redacted,
        location = currentLocation(),
    )

    private fun incompleteIssue(expected: String) = issueAtCurrent(
        category = if (requireObject) "Incomplete JSON arguments for tool" else "Incomplete JSON",
        exact = "Unexpected end of JSON input; expected $expected",
        redacted = "unexpected end of input; expected $expected",
    )

    private fun unexpectedCharIssue(expected: String): JsonScanIssue {
        val ch = peek()
        return issueAtCurrent(
            category = if (requireObject && pos == 0) "JSON arguments for tool must be an object" else "Invalid JSON arguments for tool",
            exact = "Unexpected character ${describeChar(ch)}; expected $expected",
            redacted = "unexpected character (${describeCharRedacted(ch)}); expected $expected",
        )
    }

    private class ScanStopException(val issue: JsonScanIssue) : RuntimeException()
}

private fun Char.isJsonWhitespace(): Boolean = this == ' ' || this == '\t' || this == '\n' || this == '\r'
private fun Char.isHexDigit(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
private fun Char.hexValue(): Int = when (this) {
    in '0'..'9' -> this - '0'
    in 'a'..'f' -> this - 'a' + 10
    else -> this - 'A' + 10
}

private fun codePointLabel(ch: Char): String =
    "U+" + ch.code.toString(16).uppercase().padStart(4, '0')

private fun describeChar(ch: Char): String = when (ch) {
    '\n' -> "'\\n' (U+000A)"
    '\r' -> "'\\r' (U+000D)"
    '\t' -> "'\\t' (U+0009)"
    else -> if (ch.code < 0x20) "(CTRL ${codePointLabel(ch)})" else "'$ch' (${codePointLabel(ch)})"
}

private fun describeCharRedacted(ch: Char): String = when {
    ch in setOf('{', '}', '[', ']', ':', ',', '"', '\\') -> "'$ch' ${codePointLabel(ch)}"
    else -> codePointLabel(ch)
}

private val STRICT_INT_REGEX = Regex("^-?(0|[1-9][0-9]*)$")
