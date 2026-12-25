package io.github.mangi.eta.ui.markdown

/** Bounded lexical decoration, not a compiler or language detector. Offsets are UTF-16, like Compose. */
internal enum class MarkdownSyntaxKind(val token: kotlin.String) {
    Keyword("syntaxKeyword"), String("syntaxString"), Number("syntaxNumber"),
    Comment("syntaxComment"), Function("syntaxFunction"), Type("syntaxType"),
}

internal data class MarkdownSyntaxToken(val start: Int, val end: Int, val kind: MarkdownSyntaxKind)

internal const val MARKDOWN_SYNTAX_MAX_CHARS = 20_000
internal const val MARKDOWN_SYNTAX_MAX_TOKENS = 2_048

/** Common aliases match the pinned host's code_block.dart; unsupported grammars stay plain. */
internal fun markdownSyntaxLanguage(language: String?): String? {
    val raw = language?.trim()?.lowercase() ?: return null
    val canonical = when (raw) {
        "js", "jsx", "mjs", "cjs", "node" -> "javascript"
        "ts", "tsx" -> "typescript"
        "kt", "kts" -> "kotlin"
        "py" -> "python"
        "sh", "zsh", "fish" -> "bash"
        "console" -> "shell"
        "yml" -> "yaml"
        "toml", "conf", "cfg" -> "ini"
        "c++", "cc", "cxx", "hpp" -> "cpp"
        "h" -> "c"
        "cs", "c#" -> "csharp"
        "rs" -> "rust"
        "rb" -> "ruby"
        "ps1", "pwsh", "ps" -> "powershell"
        "jsonc", "json5", "jsonl" -> "json"
        "psql", "mysql", "postgresql", "sqlite" -> "sql"
        "html", "htm", "svg" -> "xml"
        "sass" -> "scss"
        "docker" -> "dockerfile"
        "make" -> "makefile"
        "env" -> "properties"
        else -> raw
    }
    return canonical.takeIf { it in syntaxLanguages }
}

/** One forward scan; strings/comments own their contents, and a capped tail remains untouched. */
internal fun markdownSyntaxTokens(code: String, language: String?): List<MarkdownSyntaxToken> {
    if (code.isEmpty() || code.length > MARKDOWN_SYNTAX_MAX_CHARS) return emptyList()
    val lang = markdownSyntaxLanguage(language) ?: return emptyList()
    val hash = lang in hashLanguages
    val sql = lang == "sql"
    val xml = lang == "xml"
    val data = lang in setOf("json", "yaml", "ini", "properties")
    val keywords = when {
        sql -> sqlKeywords
        lang == "python" -> pythonKeywords
        data -> dataKeywords
        hash -> scriptKeywords
        else -> codeKeywords
    }
    val out = ArrayList<MarkdownSyntaxToken>()
    var i = 0
    var tagName = false
    fun starts(text: String): Boolean = code.startsWith(text, i)
    fun emit(start: Int, kind: MarkdownSyntaxKind) { out.add(MarkdownSyntaxToken(start, i, kind)) }
    while (i < code.length && out.size < MARKDOWN_SYNTAX_MAX_TOKENS) {
        val start = i
        val ch = code[i]
        val lineComment = (hash && ch == '#' && (lang !in setOf("bash", "shell", "yaml") || i == 0 || code[i - 1].isWhitespace())) ||
            (sql && starts("--")) || (!hash && !sql && !xml && starts("//"))
        val blockEnd = when {
            xml && starts("<!--") -> "-->"
            !hash && starts("/*") -> "*/"
            lang == "powershell" && starts("<#") -> "#>"
            else -> null
        }
        when {
            lineComment -> {
                while (i < code.length && code[i] != '\n' && code[i] != '\r') i++
                emit(start, MarkdownSyntaxKind.Comment)
            }
            blockEnd != null -> {
                i += if (xml) 4 else 2
                while (i < code.length && !code.startsWith(blockEnd, i)) i++
                i = (i + blockEnd.length).coerceAtMost(code.length)
                emit(start, MarkdownSyntaxKind.Comment)
            }
            ch == '"' || ch == '\'' || (ch == '`' && lang in setOf("javascript", "typescript", "go", "bash", "shell")) -> {
                val triple = (lang == "python" || lang == "kotlin") && code.startsWith(ch.toString().repeat(3), i)
                val width = if (triple) 3 else 1
                val delimiter = ch.toString().repeat(width)
                i += width
                while (i < code.length) {
                    if (!triple && code[i] == '\\') { i = (i + 2).coerceAtMost(code.length); continue }
                    if (code.startsWith(delimiter, i)) {
                        i += width
                        if (sql && i < code.length && code[i] == ch) { i++; continue }
                        break
                    }
                    i++
                }
                var next = i
                while (next < code.length && code[next].isWhitespace()) next++
                // JSON/YAML property names map to attr in the host, not the six syntax roles.
                if (!data || next == code.length || code[next] != ':') emit(start, MarkdownSyntaxKind.String)
            }
            ch.isDigit() -> {
                i++
                while (i < code.length) {
                    val next = code[i]
                    if (next.isLetterOrDigit() || next == '_' || (next == '.' && i + 1 < code.length && code[i + 1].isDigit()) ||
                        ((next == '+' || next == '-') && code[i - 1] in "eEpP")) i++ else break
                }
                emit(start, MarkdownSyntaxKind.Number)
            }
            ch.isLetter() || ch == '_' || ch == '$' -> {
                i++
                while (i < code.length && (code[i].isLetterOrDigit() || code[i] == '_' || code[i] == '$')) i++
                val word = code.substring(start, i)
                var next = i
                while (next < code.length && code[next].isWhitespace()) next++
                val kind = when {
                    xml && tagName -> MarkdownSyntaxKind.Keyword
                    (if (sql) word.lowercase() else word) in keywords -> MarkdownSyntaxKind.Keyword
                    !data && !xml && (word in builtinTypes || ch.isUpperCase()) -> MarkdownSyntaxKind.Type
                    !data && !xml && next < code.length && code[next] == '(' -> MarkdownSyntaxKind.Function
                    else -> null
                }
                if (kind != null) emit(start, kind)
                tagName = false
            }
            else -> { if (xml && ch == '<') tagName = true; i++ }
        }
    }
    return out
}

private fun words(value: String): Set<String> = value.split(' ').toSet()
private val syntaxLanguages = words("kotlin java javascript typescript c cpp csharp dart swift rust go scala groovy python ruby bash shell powershell yaml ini properties dockerfile makefile sql json css scss less xml")
private val hashLanguages = words("python ruby bash shell powershell yaml ini properties dockerfile makefile")
private val dataKeywords = words("true false null True False None yes no on off")
private val pythonKeywords = words("and as assert async await break case class continue def del elif else except finally for from global if import in is lambda match nonlocal not or pass raise return try while with yield True False None")
private val scriptKeywords = words("if then else elif fi for while do done in case esac function def class return end unless until begin rescue ensure true false nil null True False None FROM RUN CMD ENTRYPOINT COPY ADD ENV ARG WORKDIR USER EXPOSE VOLUME")
private val sqlKeywords = words("select from where join left right inner outer cross on as and or not null true false is in exists union all distinct group by order asc desc having limit offset insert into values update set delete create table alter drop index primary key foreign references default constraint case when then else end begin commit rollback with returning")
private val codeKeywords = words("abstract actual as assert async await base break case catch class companion const constructor continue data debugger default defer delegate delete do dynamic else enum event expect export extends extern external false final finally fixed fn for foreach friend fun function get goto if implements import in infix init inline instanceof interface internal is let lock match module mut namespace native new null nullptr object open operator out override package params partial private protected protocol public readonly record ref register reified requires return sealed set sizeof static strictfp struct super suspend switch synchronized template this throw throws trait transient true try type typealias typedef typeof union unsafe unsigned use using val var virtual void volatile when where while with yield")
private val builtinTypes = words("Any Array Boolean Byte Char Double Float Int Long Nothing Number Object Promise Set Short String Unit Vec bool byte char double float int long short size_t string u8 u16 u32 u64 i8 i16 i32 i64 usize void")
