package rx.beta.blocker.autofill

import android.app.assist.AssistStructure
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue

/**
 * Phase 6D: the AssistStructure walk, extracted from the fill path so the save path
 * can reuse it (the card's rule: reuse the same walker, do not fork it). The logic is
 * byte-for-byte the merged 6C walker: per-node web origin (a node's own when it
 * reports one, otherwise the nearest ancestor's), FieldNodes for every node with a
 * non-null autofillId, the 5,000-node bound, and the node's own text VALUE for the
 * save path.
 */
class StructureWalker(private val maxNodes: Int = 5_000) {

    /**
     * One walked screen: flat FieldNodes in document order, each node's own web
     * origin, and each node's TEXT VALUE (what the owner typed or what a dataset
     * filled — the save path reads these; the fill path ignores them).
     */
    class Screen(
        val packageName: String?,
        val nodes: List<FieldNode>,
        val ids: List<AutofillId?>,
        val domains: List<String?>,
        val schemes: List<String?>,
        val values: List<String?>,
    ) {
        fun idOf(key: Int?): AutofillId? = key?.let { ids.getOrNull(it) }
        fun domainOf(key: Int): String? = domains.getOrNull(key)
        fun schemeOf(key: Int): String? = schemes.getOrNull(key)
        fun nodeOf(key: Int): FieldNode? = nodes.getOrNull(key)

        /** The node's text value, or null (non-text or no value). */
        fun valueOf(key: Int): String? = values.getOrNull(key)
    }

    /**
     * Walk every window's root view node depth-first, bounded by [maxNodes] (beyond
     * the bound: null, the caller answers nothing). Builds a FieldNode for every node
     * with a non-null autofillId, each with its own web origin.
     */
    fun walk(structure: AssistStructure): Screen? {
        val packageName = structure.activityComponent?.packageName
        val nodes = mutableListOf<FieldNode>()
        val ids = mutableListOf<AutofillId?>()
        val domains = mutableListOf<String?>()
        val schemes = mutableListOf<String?>()
        val values = mutableListOf<String?>()
        var visited = 0
        for (w in 0 until structure.windowNodeCount) {
            val root = structure.getWindowNodeAt(w).rootViewNode
            visited = walkNode(root, visited, nodes, ids, domains, schemes, values, null, null)
            if (visited > maxNodes) return null
        }
        return Screen(packageName, nodes, ids, domains, schemes, values)
    }

    /** Depth-first node walk, returning the new visit count. */
    private fun walkNode(
        node: AssistStructure.ViewNode,
        visited: Int,
        nodes: MutableList<FieldNode>,
        ids: MutableList<AutofillId?>,
        domains: MutableList<String?>,
        schemes: MutableList<String?>,
        values: MutableList<String?>,
        inheritedDomain: String?,
        inheritedScheme: String?,
    ): Int {
        if (visited > maxNodes) return visited
        val ownDomain = node.webDomain?.takeIf { it.isNotBlank() }
        val domain = ownDomain ?: inheritedDomain
        val scheme = if (ownDomain != null) node.webScheme else inheritedScheme
        val id = node.autofillId
        if (id != null) {
            ids.add(id)
            domains.add(domain)
            schemes.add(scheme)
            values.add(textValueOf(node))
            nodes.add(
                FieldNode(
                    key = ids.size - 1,
                    focused = node.isFocused,
                    autofillHints = node.autofillHints?.toList().orEmpty(),
                    inputType = node.inputType,
                    idEntry = node.idEntry,
                    hint = node.hint,
                    htmlType = node.htmlInfo?.attributes
                        ?.firstOrNull { it.first == "type" }?.second,
                    htmlAutocomplete = node.htmlInfo?.attributes
                        ?.firstOrNull { it.first == "autocomplete" }?.second,
                    visible = node.visibility == android.view.View.VISIBLE,
                ),
            )
        }
        var count = visited + 1
        for (i in 0 until node.childCount) {
            count = walkNode(
                node.getChildAt(i), count, nodes, ids, domains, schemes, values, domain, scheme,
            )
            if (count > maxNodes) return count
        }
        return count
    }

    /**
     * The text VALUE a node holds in the assist structure (the save path reads what
     * the owner typed, or what a dataset filled). A non-text or null value is null.
     */
    fun textValueOf(node: AssistStructure.ViewNode): String? {
        val value: AutofillValue? = node.autofillValue ?: return null
        if (!value.isText) return null
        return value.textValue?.toString()
    }

}
