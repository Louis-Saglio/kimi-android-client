package fr.louissaglio.kimi.android.data.sessions

/**
 * Labels each cwd by its last path segment, prepending parent segments while another cwd
 * has the same label (`/home/a/app` and `/home/b/app` give `a/app` and `b/app`). A label
 * depends on the whole set. Null cwds and `/` are absent from the result.
 */
fun workspaceLabelsFor(cwds: Collection<String?>): Map<String, String> {
    // Leaf-first; "/x/app/" and "/x/app" get the same segments.
    val tails = cwds.filterNotNull().distinct().mapNotNull { cwd ->
        val segments = cwd.trimEnd('/').split('/').filter(String::isNotEmpty)
        if (segments.isEmpty()) null else cwd to segments.asReversed()
    }.toMap()
    val depths = tails.mapValuesTo(HashMap()) { 1 }
    while (true) {
        val colliding = tails.keys
            .groupBy { cwd -> labelAt(tails.getValue(cwd), depths.getValue(cwd)) }
            .values.filter { it.size > 1 }
            .flatten()
        if (colliding.isEmpty()) break
        // When no colliding cwd can extend, the paths differ only by repeated slashes and
        // the loop would never end.
        var extended = false
        for (cwd in colliding) {
            if (depths.getValue(cwd) < tails.getValue(cwd).size) {
                depths[cwd] = depths.getValue(cwd) + 1
                extended = true
            }
        }
        if (!extended) break
    }
    return tails.mapValues { (cwd, segments) -> labelAt(segments, depths.getValue(cwd)) }
}

private fun labelAt(leafFirstSegments: List<String>, depth: Int): String =
    leafFirstSegments.take(depth).asReversed().joinToString("/")
