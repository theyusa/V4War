package io.nekohasekai.sagernet.diagnostics

/** Package identifiers only; no wildcards, files, commands or component names. */
object DiagnosticPackages {
    private val pattern = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
    fun parse(value: Any?): List<String> {
        val list = value as? List<*> ?: error("Expected package array")
        require(list.size <= 64) { "Too many packages" }
        val packages = list.map {
            val name = it as? String ?: error("Expected package identifier")
            require(name.length <= 255 && name.matches(pattern)) { "Invalid package identifier" }
            name
        }
        require(packages.distinct().size == packages.size) { "Duplicate package" }
        return packages
    }
}