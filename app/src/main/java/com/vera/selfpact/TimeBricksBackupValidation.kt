package com.vera.selfpact

import org.json.JSONObject
import org.json.JSONArray

// Strict JSON and v1–v6 shape validation ported from the supplied Time Bricks reference.
internal class StrictBackupJson(private val source: String) {
    private var at = 0
    private var nodes = 0
    private fun space() { while (at < source.length && source[at] in " \r\n\t") at++ }
    private fun take(c: Char): Boolean { space(); return if (at < source.length && source[at] == c) { at++; true } else false }
    private fun need(c: Char) { require(take(c)) { "JSON 结构不完整" } }
    private fun string(): String {
        space(); val start = at; need('"')
        while (at < source.length) {
            val c = source[at++]
            if (c == '"') {
                val decoded = org.json.JSONTokener(source.substring(start, at)).nextValue() as String
                require(decoded.indices.all { i -> when {
                    decoded[i].isHighSurrogate() -> i + 1 < decoded.length && decoded[i + 1].isLowSurrogate()
                    decoded[i].isLowSurrogate() -> i > 0 && decoded[i - 1].isHighSurrogate()
                    else -> true
                } }) { "JSON 包含不完整的 Unicode 字符" }
                return decoded
            }
            require(c >= ' ') { "JSON 字符串含控制字符" }
            if (c == '\\') {
                require(at < source.length) { "JSON 转义不完整" }
                val escaped = source[at++]
                require(escaped in "\"\\/bfnrtu") { "JSON 转义无效" }
                if (escaped == 'u') repeat(4) {
                    require(at < source.length && source[at++] in "0123456789abcdefABCDEF") { "JSON Unicode 转义无效" }
                }
            }
        }
        error("JSON 字符串不完整")
    }
    private fun value(depth: Int): Any {
        require(depth <= 32 && ++nodes <= 500000) { "备份结构过大或嵌套过深" }
        space(); require(at < source.length) { "备份为空或不完整" }
        return when (source[at]) {
            '{' -> {
                at++; val result = JSONObject(); val keys = mutableSetOf<String>()
                if (!take('}')) {
                    do { val key = string(); require(keys.add(key)) { "JSON 字段重复：$key" }
                        need(':'); result.put(key, value(depth + 1))
                    } while (take(','))
                    need('}')
                }; result
            }
            '[' -> {
                at++; val result = JSONArray()
                if (!take(']')) { do { result.put(value(depth + 1)) } while (take(',')); need(']') }; result
            }
            '"' -> string()
            't', 'f', 'n' -> {
                val token = when (source[at]) { 't' -> "true"; 'f' -> "false"; else -> "null" }
                require(source.startsWith(token, at)) { "JSON 值无效" }; at += token.length
                when (token) { "true" -> true; "false" -> false; else -> JSONObject.NULL }
            }
            else -> {
                val start = at
                while (at < source.length && source[at] in "-+0123456789.eE") at++
                val number = source.substring(start, at)
                require(number.length <= 64) { "JSON 数字过长" }
                require(number.matches(Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?"))) { "JSON 数字无效" }
                if (number.none { it in ".eE" }) number.toLongOrNull() ?: error("整数超出范围")
                else number.toDouble().also { require(it.isFinite()) { "数字超出范围" } }
            }
        }
    }
    fun read(): JSONObject {
        val result = value(0); space()
        require(at == source.length && result is JSONObject) { "备份不是完整 JSON 对象" }
        return result
    }
}

internal fun validateBackupShape(root: JSONObject) {
    val version = root.get("version")
    require(version is Long && version in 1..6) { "不支持此数据版本" }
    fun fields(obj: JSONObject, strings: Set<String> = emptySet(), ints: Set<String> = emptySet(),
        longs: Set<String> = emptySet(), bools: Set<String> = emptySet(), arrays: Set<String> = emptySet(),
        objects: Set<String> = emptySet(), floats: Set<String> = emptySet(), nullable: Set<String> = emptySet(),
        optional: Set<String> = emptySet()) {
        val allowed = strings + ints + longs + bools + arrays + objects + floats
        require(obj.keys().asSequence().all { it in allowed }) { "备份含未知字段，请使用匹配的应用版本" }
        require((allowed - optional).all { obj.has(it) }) { "备份字段缺失" }
        allowed.filter { obj.has(it) }.forEach { key ->
            val value = obj.get(key)
            require(if (value == JSONObject.NULL) key in nullable else when (key) {
                in strings -> value is String
                in ints -> value is Long && value in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()
                in longs -> value is Long
                in bools -> value is Boolean
                in arrays -> value is JSONArray
                in objects -> value is JSONObject
                in floats -> value is Number && value.toDouble().isFinite()
                else -> false
            }) { "备份字段类型无效：$key" }
        }
    }
    fun each(array: JSONArray, action: (JSONObject) -> Unit) { repeat(array.length()) { action(array.getJSONObject(it)) } }
    fun events(array: JSONArray, legacy: Boolean = false) { each(array) {
        fields(it, strings = setOf("id", "categoryId", "childId") + (if (version >= 6) setOf("scheduleIdentity") else emptySet()),
            ints = setOf("start", "end"), optional = (if (legacy) setOf("id") else emptySet()) + "scheduleIdentity")
    } }
    fields(root, ints = setOf("version"), arrays = setOf("categories", "days", "templates", "defaultHistory", "repeatRules", "repeatExceptions", "categoryPauses", "removedDemoIds"),
        objects = setOf("settings"), optional = buildSet {
            add("removedDemoIds"); if (version < 5) add("categoryPauses")
            if (version < 4) addAll(listOf("repeatRules", "repeatExceptions"))
            if (version < 3) addAll(listOf("templates", "defaultHistory", "settings"))
        })
    // Version downgrading must not silently discard newer sections.
    require(version >= 5 || !root.has("categoryPauses")) { "归档区间与版本不匹配" }
    require(version >= 4 || !root.has("repeatRules") && !root.has("repeatExceptions")) { "重复数据与版本不匹配" }
    require(version >= 3 || !root.has("templates") && !root.has("defaultHistory")) { "模板数据与版本不匹配" }
    require(version < 3 || !root.has("removedDemoIds")) { "旧版日期数据与版本不匹配" }
    each(root.getJSONArray("categories")) { c ->
        fields(c, strings = setOf("id", "name"), ints = setOf("color"), bools = setOf("archived"), arrays = setOf("children"))
        each(c.getJSONArray("children")) { fields(it, strings = setOf("id", "name"), ints = setOf("color"), bools = setOf("archived")) }
    }
    each(root.getJSONArray("days")) { fields(it, longs = setOf("day"), arrays = setOf("events")); events(it.getJSONArray("events"), version < 3) }
    root.optJSONObject("settings")?.let {
        val modern = setOf("themeMode", "themeHex", "fontScale", "spacingScale", "cornerDp", "eventOpacity", "recentColors")
        fields(it, strings = setOf("themeMode", "themeHex"), ints = setOf("mainRows", "childRows"), bools = setOf("darkTheme"),
            floats = setOf("fontScale", "spacingScale", "cornerDp", "eventOpacity"), arrays = setOf("recentColors"),
            optional = if (version < 5) modern + setOf("mainRows", "childRows", "darkTheme") else setOf("eventOpacity"))
        it.optJSONArray("recentColors")?.let { a -> repeat(a.length()) { i -> require(a.get(i) is String) { "最近颜色无效" } } }
    }
    root.optJSONArray("removedDemoIds")?.let { a -> each(a) {
        fields(it, longs = setOf("day"), arrays = setOf("ids"))
        val ids = it.getJSONArray("ids"); repeat(ids.length()) { i -> require(ids.get(i) is String) { "旧版事件ID无效" } }
    } }
    root.optJSONArray("templates")?.let { a -> each(a) {
        fields(it, strings = setOf("id", "name"), ints = setOf("revision"), bools = setOf("archived"), arrays = setOf("events"), optional = if (version < 5) setOf("archived") else emptySet())
        events(it.getJSONArray("events"))
    } }
    root.optJSONArray("defaultHistory")?.let { a -> each(a) {
        fields(it, strings = setOf("templateId", "name"), ints = setOf("revision"), longs = setOf("fromDay"), arrays = setOf("events"), nullable = setOf("templateId"))
        events(it.getJSONArray("events"))
    } }
    root.optJSONArray("repeatRules")?.let { a -> each(a) { rule ->
        fields(rule, strings = setOf("id"), arrays = setOf("versions"))
        each(rule.getJSONArray("versions")) {
            fields(it, strings = setOf("name", "status"), ints = setOf("revision"), longs = setOf("fromDay", "startDay", "endDay"),
                arrays = setOf("events", "weekdays"), bools = if (version >= 5) setOf("removed") else emptySet(), nullable = setOf("endDay"))
            events(it.getJSONArray("events"))
            val days = it.getJSONArray("weekdays"); repeat(days.length()) { i -> require(days.get(i) is Long && days.getLong(i) in 1..7) { "星期无效" } }
        }
    } }
    root.optJSONArray("repeatExceptions")?.let { a -> each(a) {
        fields(it, strings = setOf("ruleId"), longs = setOf("day"), arrays = setOf("replacement"), nullable = setOf("replacement"))
        if (!it.isNull("replacement")) events(it.getJSONArray("replacement"))
    } }
    root.optJSONArray("categoryPauses")?.let { a -> each(a) {
        fields(it, strings = setOf("parentId", "childId"), longs = setOf("fromDay", "untilDay"), nullable = setOf("childId", "untilDay"))
    } }
}

