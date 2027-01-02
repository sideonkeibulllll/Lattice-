package com.yiyan.lattice.data

import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer

/**
 * 星图源语言（v1）与解释器：AI / 人只写「名字 + 内容」，id、引用、查重、校验全由解释器完成。
 *
 * 名词：星域 = 一份独立的包；星图 = 包内 subject 分区；组 = category。
 * 一份源文件就是一个星域：
 *
 * ```
 * 星域 "高二计划" 版本 2 {
 *   # 从别的星域快照几颗星（编译期复制，运行时零依赖）
 *   取自 星域 "思维方法" 入 星图 "引用": "思维宫殿.组块化", "涛哥169.如何用B站看清世界？"
 *
 *   星图 "数学" {
 *     组 "函数" {
 *       节点 "导数的几何意义" 视频 "https://b23.tv/…" 时长 "25:06" 描述 "…" 前置 "组块化"
 *     }
 *   }
 * }
 * ```
 *
 * 规则：
 * - 名字写 Human 名字即可；节点 id = sha256(idScheme | 星域规范名 | 星图规范名 | 节点规范名)，纯函数、逐字节可复现；
 * - `前置` 在当前星图内按短名解析，找不到时试「星图名.节点名」跨星图，再试 `取自` 快照的短名，最后报错（带行号）；
 * - 同一张星图内节点重名 = 编译错误；跨星图同名允许（id 带星图命名空间）；
 * - 快照节点落在 `入 星图`（默认「引用」），组 = 源星图名，描述末尾附「（引自 源星域·源星图）」。
 *
 * 纯逻辑、无 Android 依赖，JVM 可直接单测。
 */
object StarScript {

    /** id 生成算法版本：升级算法时 +1，并负责旧 id 的映射迁移 */
    const val ID_SCHEME = 1

    /** 快照节点默认落点星图名 */
    const val DEFAULT_SNAPSHOT_STAR = "引用"

    private const val QUOTES = "\"\u201C\u201D\u300C\u300D"

    /* ------------------------------------------------------------------ */
    /* 诊断                                                                */
    /* ------------------------------------------------------------------ */

    data class Diagnostic(val line: Int, val message: String, val isError: Boolean)

    private fun err(line: Int, message: String) = Diagnostic(line, message, true)
    private fun warn(line: Int, message: String) = Diagnostic(line, message, false)

    /* ------------------------------------------------------------------ */
    /* 名字规范化                                                          */
    /* ------------------------------------------------------------------ */

    /** 规范名：NFKC → 折叠空白 → trim。id 与名字解析都用它，规则随 ID_SCHEME 固化 */
    fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKC)
            .trim()
            .replace(Regex("\\s+"), " ")

    private fun slug(text: String): String = normalize(text)

    /* ------------------------------------------------------------------ */
    /* 词法                                                                */
    /* ------------------------------------------------------------------ */

    private sealed class Tok {
        abstract val line: Int

        data class Word(override val line: Int, val text: String) : Tok()
        data class Str(override val line: Int, val text: String) : Tok()
        data class Num(override val line: Int, val text: String) : Tok()
        data class LBrace(override val line: Int) : Tok()
        data class RBrace(override val line: Int) : Tok()
        data class Comma(override val line: Int) : Tok()
        data class Colon(override val line: Int) : Tok()
    }

    private fun tokenize(source: String): List<Tok> {
        val out = ArrayList<Tok>()
        var line = 1
        var i = 0
        val n = source.length
        while (i < n) {
            val c = source[i]
            when {
                c == '\n' -> { line++; i++ }
                c.isWhitespace() -> i++
                c == '#' || (c == '/' && i + 1 < n && source[i + 1] == '/') -> {
                    while (i < n && source[i] != '\n') i++
                }
                c == '{' -> { out.add(Tok.LBrace(line)); i++ }
                c == '}' -> { out.add(Tok.RBrace(line)); i++ }
                c == ',' || c == '，' -> { out.add(Tok.Comma(line)); i++ }
                c == ':' || c == '：' -> { out.add(Tok.Colon(line)); i++ }
                c in QUOTES -> {
                    val sb = StringBuilder()
                    i++
                    while (i < n && source[i] !in QUOTES && source[i] != '\n') {
                        sb.append(source[i]); i++
                    }
                    if (i < n && source[i] in QUOTES) i++
                    out.add(Tok.Str(line, sb.toString().trim()))
                }
                c.isDigit() -> {
                    val sb = StringBuilder()
                    while (i < n && (source[i].isDigit() || source[i] == ':' || source[i] == '：' || source[i] == '.')) {
                        sb.append(source[i]); i++
                    }
                    out.add(Tok.Num(line, sb.toString()))
                }
                else -> {
                    val sb = StringBuilder()
                    while (i < n && !source[i].isWhitespace() && source[i] !in "{}:,，：" && source[i] !in QUOTES) {
                        sb.append(source[i]); i++
                    }
                    if (sb.isEmpty()) i++ else out.add(Tok.Word(line, sb.toString()))
                }
            }
        }
        return out
    }

    /* ------------------------------------------------------------------ */
    /* 语法树                                                              */
    /* ------------------------------------------------------------------ */

    data class NodeDecl(
        val line: Int,
        val name: String,
        val attrs: MutableMap<String, String> = LinkedHashMap(),
        val prereqs: MutableList<String> = ArrayList(),
    )

    data class GroupDecl(val line: Int, val name: String, val nodes: MutableList<NodeDecl> = ArrayList())
    data class StarDecl(val line: Int, val name: String, val groups: MutableList<GroupDecl> = ArrayList())
    data class SnapshotDecl(
        val line: Int,
        val sourceDomain: String,
        val intoStar: String,
        val refs: MutableList<String>, // 源星图.源节点
    )

    data class DomainDecl(
        val line: Int,
        val name: String,
        val version: Long,
        val stars: MutableList<StarDecl> = ArrayList(),
        val looseGroups: MutableList<GroupDecl> = ArrayList(), // 直接写在星域下的组 → 落进「内容」星图
        val looseNodes: MutableList<NodeDecl> = ArrayList(),   // 直接写在星域下的节点 → 落进「内容」星图/「未分组」
        val snapshots: MutableList<SnapshotDecl> = ArrayList(),
    )

    /* ------------------------------------------------------------------ */
    /* 解析                                                                */
    /* ------------------------------------------------------------------ */

    private class Parser(
        private val toks: List<Tok>,
        private val diagnostics: MutableList<Diagnostic>,
    ) {
        private var pos = 0

        private fun peek(): Tok? = toks.getOrNull(pos)
        private fun next(): Tok? = toks.getOrNull(pos++)

        private fun expectWord(text: String): Tok.Word? {
            val t = next()
            if (t is Tok.Word && t.text == text) return t
            if (t != null) diagnostics.add(err(t.line, "这里应该是「$text」"))
            else diagnostics.add(err(toks.lastOrNull()?.line ?: 1, "写了一半就结束了，还缺「$text」"))
            return null
        }

        private fun expectStr(what: String): Tok.Str? {
            val t = next()
            if (t is Tok.Str) return t
            if (t is Tok.Word) return Tok.Str(t.line, t.text) // 容错：没写引号的名字
            if (t is Tok.Num) return Tok.Str(t.line, t.text)
            if (t != null) diagnostics.add(err(t.line, "$what 要用引号写"))
            else diagnostics.add(err(toks.lastOrNull()?.line ?: 1, "写了一半就结束了，还缺$what"))
            return null
        }

        fun parseDomain(): DomainDecl? {
            if (expectWord("星域") == null) return null
            val name = expectStr("星域名") ?: return null
            var version = 1L
            var brace: Tok.LBrace? = null
            while (brace == null) {
                val t = peek() ?: break
                if (t is Tok.LBrace) { brace = t; next() }
                else if (t is Tok.Word && t.text == "版本") {
                    next()
                    val v = next()
                    version = (when (v) {
                        is Tok.Num -> v.text.toLongOrNull()
                        is Tok.Str -> v.text.toLongOrNull()
                        else -> null
                    } ?: 1L).coerceAtLeast(1L)
                }
                else { diagnostics.add(err(t.line, "星域名后面只允许「版本 n」或「{」")); next() }
            }
            val domain = DomainDecl(line = name.line, name = name.text, version = version)
            if (brace != null) parseBody(domain)
            return domain
        }

        private fun parseBody(domain: DomainDecl) {
            while (true) {
                val t = peek() ?: run {
                    diagnostics.add(warn(toks.lastOrNull()?.line ?: 1, "星域块少一个「}」收尾（已按文件结尾处理）"))
                    return
                }
                if (t is Tok.RBrace) { next(); return }
                when (t) {
                    is Tok.Word -> when (t.text) {
                        "取自" -> parseSnapshot(domain)
                        "星图" -> parseStar(domain)
                        "组" -> domain.looseGroups.add(parseGroup())
                        "节点" -> domain.looseNodes.add(parseNode())
                        else -> { diagnostics.add(err(t.line, "星域块里只允许「取自 / 星图 / 组 / 节点」，看到「${t.text}」")); next() }
                    }
                    else -> { diagnostics.add(err(t.line, "这里看不懂，已跳过")); next() }
                }
            }
        }

        private fun parseSnapshot(domain: DomainDecl) {
            val kw = next()!!
            if (expectWord("星域") == null) return
            val src = expectStr("来源星域名") ?: return
            var into = DEFAULT_SNAPSHOT_STAR
            var colon = false
            while (!colon) {
                val t = peek() ?: break
                if (t is Tok.Colon) { colon = true; next() }
                else if (t is Tok.Word && t.text == "入") {
                    next()
                    expectWord("星图") ?: return
                    val s = expectStr("落点星图名") ?: return
                    into = s.text
                }
                else { diagnostics.add(err(t.line, "取自 行里只允许「入 星图 加名字」或冒号")); next() }
            }
            val refs = ArrayList<String>()
            while (true) {
                val t = next() ?: break
                when (t) {
                    is Tok.Str -> refs.add(t.text)
                    is Tok.Num -> refs.add(t.text)
                    // 第一个没写引号的引用容错接受；后面的 Word 是结构关键字（如「星图」），要停
                    is Tok.Word -> { if (refs.isEmpty()) refs.add(t.text) else { pos--; break } }
                    is Tok.Comma -> Unit
                    else -> { pos--; break }
                }
            }
            if (refs.isEmpty()) diagnostics.add(err(kw.line, "取自 后面至少写一个「源星图.源节点」"))
            domain.snapshots.add(SnapshotDecl(kw.line, src.text, into, refs))
        }

        private fun parseStar(domain: DomainDecl) {
            next() // 星图
            val name = expectStr("星图名") ?: return
            val star = StarDecl(name.line, name.text)
            val t = next()
            if (t !is Tok.LBrace) {
                diagnostics.add(err(t?.line ?: name.line, "星图名后面要接「{」"))
                domain.stars.add(star)
                return
            }
            while (true) {
                val w = peek() ?: run {
                    diagnostics.add(warn(name.line, "星图「${name.text}」少一个「}」收尾"))
                    domain.stars.add(star)
                    return
                }
                if (w is Tok.RBrace) { next(); break }
                when (w) {
                    is Tok.Word -> when (w.text) {
                        "组" -> star.groups.add(parseGroup())
                        "节点" -> star.groups.add(GroupDecl(w.line, "未分组", arrayListOf(parseNode())))
                        else -> { diagnostics.add(err(w.line, "星图块里只允许「组 / 节点」，看到「${w.text}」")); next() }
                    }
                    else -> { diagnostics.add(err(w.line, "这里看不懂，已跳过")); next() }
                }
            }
            domain.stars.add(star)
        }

        private fun parseGroup(): GroupDecl {
            next() // 组
            val name = expectStr("组名") ?: return GroupDecl(1, "未分组")
            val group = GroupDecl(name.line, name.text)
            val t = next()
            if (t !is Tok.LBrace) {
                diagnostics.add(err(t?.line ?: name.line, "组名后面要接「{」"))
                return group
            }
            while (true) {
                val w = peek() ?: run {
                    diagnostics.add(warn(name.line, "组「${name.text}」少一个「}」收尾"))
                    return group
                }
                if (w is Tok.RBrace) { next(); break }
                when (w) {
                    is Tok.Word -> if (w.text == "节点") group.nodes.add(parseNode())
                    else -> { diagnostics.add(err(w.line, "组块里只允许「节点」，看到「${(w as? Tok.Word)?.text ?: "其他内容"}」")); next() }
                }
            }
            return group
        }

        private fun parseNode(): NodeDecl {
            val kw = next()!! // 节点
            val name = expectStr("节点名") ?: return NodeDecl(kw.line, "未命名")
            val node = NodeDecl(kw.line, name.text)
            var brace: Tok.LBrace? = null
            loop@ while (true) {
                val t = peek() ?: break
                if (t.line != kw.line) break@loop // 行内属性到行尾为止，下一行可能是新节点
                if (t is Tok.LBrace) { brace = t; next(); break }
                when (t) {
                    is Tok.Word -> parseAttr(node, inline = true)
                    is Tok.Str, is Tok.Num -> { diagnostics.add(err(t.line, "「${name.text}」后面出现多余的值")); next() }
                    is Tok.Comma -> next()
                    else -> break@loop
                }
            }
            if (brace != null) {
                while (true) {
                    val w = peek() ?: run {
                        diagnostics.add(warn(name.line, "节点「${name.text}」少一个「}」收尾"))
                        return node
                    }
                    if (w is Tok.RBrace) { next(); return node }
                    when (w) {
                        is Tok.Word -> parseAttr(node, inline = false)
                        else -> { diagnostics.add(err(w.line, "节点块里只允许属性（视频/时长/前置…）")); next() }
                    }
                }
            }
            return node
        }

        private fun parseAttr(node: NodeDecl, inline: Boolean) {
            val kw = next() as? Tok.Word ?: return
            val kwLine = kw.line
            fun readValues(): List<String> {
                val values = ArrayList<String>()
                while (true) {
                    val t = next() ?: return values
                    if (t.line != kwLine) { pos--; return values }
                    when (t) {
                        is Tok.Str -> values.add(t.text)
                        is Tok.Num -> values.add(t.text)
                        is Tok.Word -> {
                            if (inline && values.isEmpty() && kw.text != "前置") values.add(t.text)
                            else { pos--; return values }
                        }
                        is Tok.Comma -> if (values.isEmpty()) diagnostics.add(err(t.line, "「${kw.text}」后面少了值"))
                        else -> { pos--; return values }
                    }
                    if (!inline && kw.text != "前置") return values
                }
            }
            when (kw.text) {
                "视频" -> readValues().firstOrNull()?.let { node.attrs["video"] = it }
                    ?: diagnostics.add(err(kw.line, "视频 后面要写链接"))
                "时长" -> readValues().firstOrNull()?.let { node.attrs["duration"] = it }
                    ?: diagnostics.add(err(kw.line, "时长 后面要写 mm:ss"))
                "难度" -> readValues().firstOrNull()?.let { node.attrs["tier"] = it }
                "教材" -> readValues().firstOrNull()?.let { node.attrs["book"] = it }
                "章节" -> readValues().firstOrNull()?.let { node.attrs["chapter"] = it }
                "描述" -> readValues().firstOrNull()?.let { node.attrs["description"] = it }
                "排序" -> readValues().firstOrNull()?.let { node.attrs["section"] = it }
                "前置" -> node.prereqs.addAll(readValues())
                else -> {
                    diagnostics.add(warn(kw.line, "不认识的属性「${kw.text}」，已忽略"))
                    readValues()
                }
            }
            if (!inline && kw.text == "前置" && node.prereqs.isEmpty()) diagnostics.add(err(kw.line, "前置 后面至少写一个节点名"))
        }
    }

    /* ------------------------------------------------------------------ */
    /* 编译                                                                */
    /* ------------------------------------------------------------------ */

    data class CompileResult(
        val domain: StarDomainModel?,
        val version: Long,
        val diagnostics: List<Diagnostic>,
        /** 编译期快照引用的来源星域规范名（去重） */
        val snapshotSources: List<String>,
        /** 引用清单：源星域/源星图/源节点 */
        val refSources: List<String>,
        /** 快照时源星域的内容指纹：源域名 → 指纹（用于「上游已更新」提示） */
        val snapshotHashes: Map<String, String> = emptyMap(),
    )

    data class Catalog(
        val domainName: String,
        val stars: List<StarLine>,
    ) {
        data class StarLine(val name: String, val nodeCount: Int, val groups: List<GroupLine>)
        data class GroupLine(val name: String, val nodeNames: List<String>)

        fun toText(): String = buildString {
            appendLine("# Lattice 星域清单 v1 · $domainName（${stars.sumOf { it.nodeCount }} 颗星 · ${stars.size} 张星图）")
            stars.forEach { s ->
                appendLine("[${s.name}] ${s.nodeCount} 颗星")
                s.groups.forEach { g -> appendLine("  ${g.name}: ${g.nodeNames.joinToString(" | ")}") }
            }
        }.trimEnd()
    }

    /** 生成给 AI 读的三级纯名字清单（星域 / 星图 / 组: 节点名） */
    fun catalog(model: StarDomainModel): Catalog {
        val stars = subjectsOf(model.nodes).map { s ->
            val nodes = model.nodes.filter { it.subject == s }
            val groups = nodes.map { it.category }.distinct().map { g ->
                Catalog.GroupLine(g, nodes.filter { it.category == g }.map { it.name })
            }
            Catalog.StarLine(s, nodes.size, groups)
        }
        return Catalog(model.title, stars)
    }

    /** 生成 JSON 版清单（和 catalog 同内容，方便程序处理） */
    fun catalogJson(model: StarDomainModel): String {
        val cat = catalog(model)
        return JSONObject().apply {
            put("schemaVersion", 1)
            put("domain", cat.domainName)
            put("stars", JSONArray().apply {
                cat.stars.forEach { s ->
                    put(JSONObject().apply {
                        put("name", s.name)
                        put("count", s.nodeCount)
                        put("groups", JSONArray().apply {
                            s.groups.forEach { g ->
                                put(JSONObject().apply {
                                    put("name", g.name)
                                    put("nodes", JSONArray(g.nodeNames))
                                })
                            }
                        })
                    })
                }
            })
        }.toString(2)
    }

    /**
     * 星域内容指纹：按 id 排序的节点字段 + 排序后的前置关系（不含标题——改名不算内容变化）。
     * 快照引用在编译时记下源星域的指纹，之后对比当前指纹即可知道「上游是否已更新」。
     */
    fun contentFingerprint(model: StarDomainModel): String {
        val sb = StringBuilder()
        model.nodes.sortedBy { it.id }.forEach { n ->
            sb.append(
                listOf(
                    n.id, n.subject, n.category, n.name, n.level, n.tier, n.book, n.chapter,
                    n.section.toString(), n.bvid, n.aid.toString(), n.page.toString(), n.part,
                    n.durationSec.toString(), n.duration, n.customVideoUrl, n.description,
                ).joinToString("\u0001"),
            ).append('\n')
        }
        model.prereqs.toSortedMap().forEach { (to, list) ->
            if (list.isNotEmpty()) {
                sb.append(to).append('\u0002').append(list.sorted().distinct().joinToString("\u0001")).append('\n')
            }
        }
        return sha256(sb.toString())
    }

    /**
     * 编译一份源文件。
     * resolveDomain：按名字查已存在的星域模型（供「取自」快照）；返回 null 表示该星域不存在。
     */
    fun compile(
        source: String,
        resolveDomain: (String) -> StarDomainModel? = { null },
    ): CompileResult {
        val diagnostics = ArrayList<Diagnostic>()
        val toks = tokenize(source)
        if (toks.isEmpty()) return CompileResult(null, 1L, listOf(err(1, "文件是空的")), emptyList(), emptyList())
        val decl = Parser(toks, diagnostics).parseDomain()
            ?: return CompileResult(
                null, 1L,
                diagnostics + err(1, "没找到「星域 加名字 加 {」开头"),
                emptyList(), emptyList(),
            )

        val domainName = slug(decl.name)
        if (domainName.isEmpty()) diagnostics.add(err(decl.line, "星域名不能为空"))

        data class Built(val star: String, val group: String, val node: NodeDecl)

        val built = ArrayList<Built>()
        decl.stars.forEach { star ->
            val starName = slug(star.name)
            if (starName.isEmpty()) diagnostics.add(err(star.line, "星图名不能为空"))
            if (star.groups.isEmpty()) diagnostics.add(warn(star.line, "星图「${star.name}」里没有节点"))
            star.groups.forEach { g ->
                val groupName = slug(g.name)
                if (groupName.isEmpty()) diagnostics.add(err(g.line, "组名不能为空"))
                if (g.nodes.isEmpty()) diagnostics.add(warn(g.line, "组「${g.name}」里没有节点"))
                g.nodes.forEach { built.add(Built(starName, groupName, it)) }
            }
        }
        // 直接写在星域下的组 / 节点 → 落进「内容」星图
        decl.looseGroups.forEach { g ->
            val groupName = slug(g.name)
            g.nodes.forEach { built.add(Built("内容", groupName, it)) }
        }
        decl.looseNodes.forEach { n -> built.add(Built("内容", "未分组", n)) }

        // 快照：先解析（它们可能被前置引用）
        val snapshotNodes = ArrayList<KnowledgeNode>()
        val snapshotSources = ArrayList<String>()
        val refSources = ArrayList<String>()
        val snapshotHashes = LinkedHashMap<String, String>()
        val snapshotByName = HashMap<String, KnowledgeNode>() // 规范短名 → 节点
        decl.snapshots.forEach { snap ->
            val srcName = slug(snap.sourceDomain)
            val src = resolveDomain(srcName)
            if (src == null) {
                diagnostics.add(err(snap.line, "取自 的星域「${snap.sourceDomain}」不存在（先导入它，或检查名字是否写对）"))
                return@forEach
            }
            if (srcName !in snapshotSources) snapshotSources.add(srcName)
            if (srcName !in snapshotHashes) snapshotHashes[srcName] = contentFingerprint(src)
            val intoStar = slug(snap.intoStar).ifBlank { DEFAULT_SNAPSHOT_STAR }
            val byStar = HashMap<String, List<KnowledgeNode>>()
            subjectsOf(src.nodes).forEach { s -> byStar[s] = src.nodes.filter { it.subject == s } }
            snap.refs.forEach { rawRef ->
                val ref = rawRef.trim()
                val parts = ref.split('.', '·').map { it.trim() }.filter { it.isNotEmpty() }
                if (parts.size != 2) {
                    diagnostics.add(err(snap.line, "快照引用要写「源星图.源节点」，看到「$ref」"))
                    return@forEach
                }
                val starName = parts[0]
                val nodeName = parts[1]
                val candidates = byStar.entries.firstOrNull { slug(it.key) == slug(starName) }?.value
                    ?: run {
                        diagnostics.add(err(snap.line, "星域「${snap.sourceDomain}」里没有星图「$starName」"))
                        return@forEach
                    }
                val hit = candidates.firstOrNull { slug(it.name) == slug(nodeName) }
                    ?: run {
                        diagnostics.add(err(snap.line, "星图「$starName」里没有节点「$nodeName」"))
                        return@forEach
                    }
                val snapName = slug(hit.name)
                if (snapshotByName.containsKey(snapName) || built.any { it.star == intoStar && slug(it.node.name) == snapName }) {
                    diagnostics.add(warn(snap.line, "快照「$snapName」重复出现，已只保留一份"))
                    return@forEach
                }
                val desc = buildString {
                    if (hit.description.isNotBlank()) append(hit.description).append(" ")
                    append("（引自 ${snap.sourceDomain}·$starName）")
                }
                val snapshot = KnowledgeNode(
                    id = nodeId(domainName, intoStar, snapName),
                    subject = intoStar,
                    category = slug(starName),
                    name = hit.name,
                    level = hit.level,
                    tier = hit.tier,
                    book = hit.book,
                    chapter = hit.chapter,
                    section = hit.section,
                    bvid = hit.bvid,
                    aid = hit.aid,
                    page = hit.page,
                    part = hit.part,
                    durationSec = hit.durationSec,
                    duration = hit.duration,
                    customVideoUrl = hit.customVideoUrl,
                    description = desc,
                )
                snapshotNodes.add(snapshot)
                snapshotByName[snapName] = snapshot
                refSources.add("${snap.sourceDomain}/$starName/$nodeName")
            }
        }

        // 节点定义：同星图重名 = 错误；跨星图同名允许
        val byStarName = HashMap<String, MutableSet<String>>()
        built.forEach { b ->
            val names = byStarName.getOrPut(b.star) { HashSet() }
            val name = slug(b.node.name)
            if (!names.add(name)) {
                diagnostics.add(err(b.node.line, "星图「${b.star}」里有两个「${b.node.name}」；同一张星图内名字必须唯一"))
            }
        }

        // 生成节点
        val nodes = ArrayList<KnowledgeNode>()
        val idSeen = HashSet<String>()
        built.forEach { b ->
            val nName = slug(b.node.name)
            val id = nodeId(domainName, b.star, nName)
            if (!idSeen.add(id)) {
                diagnostics.add(warn(b.node.line, "节点「${b.node.name}」与同星图内另一颗星规范化后同名，已跳过后者"))
                return@forEach
            }
            val a = b.node.attrs
            val durationText = a["duration"].orEmpty()
            val durationSec = parseDurationToSec(durationText)
            nodes.add(
                KnowledgeNode(
                    id = id,
                    subject = b.star,
                    category = b.group,
                    name = b.node.name,
                    level = "",
                    tier = a["tier"].orEmpty(),
                    book = a["book"].orEmpty(),
                    chapter = a["chapter"].orEmpty(),
                    section = a["section"]?.toIntOrNull() ?: 0,
                    bvid = "",
                    aid = 0L,
                    page = 1,
                    part = "",
                    durationSec = durationSec,
                    duration = durationText.ifBlank { formatDurationFromSec(durationSec) },
                    customVideoUrl = a["video"].orEmpty(),
                    description = a["description"].orEmpty(),
                ),
            )
        }
        nodes.addAll(snapshotNodes)

        if (nodes.isEmpty()) {
            diagnostics.add(err(decl.line, "整个星域里没有一颗星（检查「节点」是否写了）"))
            return CompileResult(null, decl.version, diagnostics, snapshotSources, refSources, snapshotHashes)
        }

        // 前置解析：短名（当前星图）→ 全域唯一短名 → 跨星图限定名 → 快照短名
        val globalByName = HashMap<String, MutableList<KnowledgeNode>>()
        nodes.forEach { n -> globalByName.getOrPut(slug(n.name)) { ArrayList() }.add(n) }
        val edges = LinkedHashMap<String, MutableList<String>>()
        fun resolveRef(from: KnowledgeNode, ref: String, line: Int): KnowledgeNode? {
            val r = slug(ref)
            if (r.isEmpty()) return null
            val dotted = r.split('.', '·').map { it.trim() }.filter { it.isNotEmpty() }
            if (dotted.size == 2) {
                val starName = dotted[0]
                val nodeName = dotted[1]
                return nodes.firstOrNull { slug(it.subject) == starName && slug(it.name) == nodeName }
                    ?: run { diagnostics.add(err(line, "前置「$ref」找不到（没有「$starName 加 $nodeName」这个组合）")); null }
            }
            nodes.firstOrNull { it.subject == from.subject && slug(it.name) == r }?.let { return it }
            val global = globalByName[r]
            if (global != null) {
                if (global.size == 1) return global.single()
                diagnostics.add(err(line, "前置「$ref」在多张星图里都有，请写成「星图名.$ref」"))
                return null
            }
            snapshotByName[r]?.let { return it }
            diagnostics.add(err(line, "前置「$ref」找不到（本星图和全域都没有这个名字；跨星图请写「星图名.节点名」）"))
            return null
        }
        built.forEach { b ->
            val from = nodes.firstOrNull { it.id == nodeId(domainName, b.star, slug(b.node.name)) } ?: return@forEach
            b.node.prereqs.forEach { ref ->
                val target = resolveRef(from, ref, b.node.line) ?: return@forEach
                if (target.id == from.id) {
                    diagnostics.add(err(b.node.line, "「${from.name}」不能以自己为前置"))
                    return@forEach
                }
                val list = edges.getOrPut(from.id) { ArrayList() }
                if (target.id !in list) list.add(target.id)
            }
        }
        val pruned = StarDomainOps.prune(nodes, edges)

        // 成环：把环上节点的前置清空，保证一定能学（与 JSON 导入行为一致）
        run {
            val indegree = HashMap<String, Int>()
            nodes.forEach { indegree[it.id] = 0 }
            val dependents = HashMap<String, MutableList<String>>()
            pruned.forEach { (to, from) ->
                indegree[to] = (indegree[to] ?: 0) + from.size
                from.forEach { f -> dependents.getOrPut(f) { ArrayList() }.add(to) }
            }
            val queue = ArrayDeque(indegree.filter { it.value == 0 }.map { it.key })
            var visited = 0
            while (queue.isNotEmpty()) {
                val id = queue.removeFirst()
                visited++
                dependents[id]?.forEach { nxt ->
                    val left = (indegree[nxt] ?: 1) - 1
                    indegree[nxt] = left
                    if (left == 0) queue.addLast(nxt)
                }
            }
            if (visited < nodes.size) {
                val cycleIds = indegree.filterValues { it > 0 }.keys
                (pruned as LinkedHashMap<String, MutableList<String>>).keys.removeAll(cycleIds)
                diagnostics.add(warn(decl.line, "前置成环（${cycleIds.size} 颗星），已断开环上的前置，保证每颗星都能学"))
            }
        }

        val model = StarDomainModel(decl.name.trim().ifBlank { "我的星域" }, nodes, pruned)
        return CompileResult(model, decl.version, diagnostics, snapshotSources, refSources, snapshotHashes)
    }

    private fun subjectsOf(nodes: List<KnowledgeNode>): List<String> = nodes.map { it.subject }.distinct()

    /** 节点 id：确定性纯函数，idScheme 升级时整个表要重新迁移 */
    fun nodeId(domainSlug: String, starSlug: String, nodeSlug: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$ID_SCHEME|$domainSlug|$starSlug|$nodeSlug".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    private fun parseDurationToSec(text: String): Int {
        val parts = text.trim().replace('：', ':').split(":")
        val sec = when (parts.size) {
            2 -> (parts[0].toIntOrNull() ?: 0) * 60 + (parts[1].toIntOrNull() ?: 0)
            3 -> (parts[0].toIntOrNull() ?: 0) * 3600 + (parts[1].toIntOrNull() ?: 0) * 60 + (parts[2].toIntOrNull() ?: 0)
            else -> text.toIntOrNull() ?: 0
        }
        return sec.coerceAtLeast(0)
    }

    private fun formatDurationFromSec(sec: Int): String {
        if (sec <= 0) return ""
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%d:%02d", m, s)
    }

    /** 源文件是不是星图源语言（而不是 lattice-map JSON）：看第一段有效内容是不是「星域」 */
    fun looksLikeScript(raw: String): Boolean {
        val text = raw.trim().removePrefix("\uFEFF")
        if (text.startsWith("{") || text.startsWith("[")) return false
        val first = tokenize(text.take(400)).firstOrNull() as? Tok.Word ?: return false
        return first.text == "星域"
    }

    /** 编译产物 → 标准 lattice-map JSON（供现有导入链路使用），并附 compiler 元数据块 */
    fun toLatticeMapJson(result: CompileResult, sourceText: String): String {
        val model = result.domain ?: throw IllegalArgumentException("编译失败")
        val root = JSONObject()
        root.put("format", "lattice-map")
        root.put("version", result.version)
        root.put("title", model.title)
        val arr = JSONArray()
        model.nodes.forEach { n ->
            arr.put(
                JSONObject().apply {
                    put("id", n.id)
                    put("subject", n.subject)
                    put("category", n.category)
                    put("name", n.name)
                    if (n.tier.isNotBlank()) put("tier", n.tier)
                    if (n.book.isNotBlank()) put("book", n.book)
                    if (n.chapter.isNotBlank()) put("chapter", n.chapter)
                    if (n.section != 0) put("section", n.section)
                    if (n.durationSec > 0) put("durationSec", n.durationSec)
                    if (n.duration.isNotBlank()) put("duration", n.duration)
                    if (n.customVideoUrl.isNotBlank()) put("videoUrl", n.customVideoUrl)
                    if (n.description.isNotBlank()) put("description", n.description)
                },
            )
        }
        root.put("nodes", arr)
        val pr = JSONObject()
        model.prereqs.forEach { (to, list) -> if (list.isNotEmpty()) pr.put(to, JSONArray(list)) }
        root.put("prereqs", pr)
        root.put(
            "compiler",
            JSONObject().apply {
                put("idScheme", ID_SCHEME)
                put("sourceHash", sha256(sourceText))
                put("snapshotSources", JSONArray(result.snapshotSources))
                put("refSources", JSONArray(result.refSources))
                if (result.snapshotHashes.isNotEmpty()) {
                    put("snapshotHashes", JSONObject(result.snapshotHashes))
                }
            },
        )
        return root.toString()
    }

    private fun sha256(text: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
}
