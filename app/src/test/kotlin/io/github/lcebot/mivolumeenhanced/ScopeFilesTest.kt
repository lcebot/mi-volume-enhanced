package io.github.lcebot.mivolumeenhanced

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The scope is listed for LSPosed, for its module repository and in the manifest's queries. A package
 * missing from the first never loads the module, and one missing from the last can miss the app's
 * broadcasts, with no error anywhere in either case.
 */
class ScopeFilesTest {
    private val scope = File("src/main/resources/META-INF/xposed/scope.list").readLines().map { it.trim() }.filter { it.isNotEmpty() }

    @Test
    fun moduleRepoListsTheScope() {
        val listed = File("../lsposed-repo/SCOPE").readText().trim().removeSurrounding("[", "]")
            .split(',').map { it.trim().removeSurrounding("\"") }
        assertEquals(scope.toSet(), listed.toSet())
    }

    @Test
    fun manifestQueriesTheScope() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        for (pkg in scope) assertTrue("<package android:name=\"$pkg\" />" in manifest, "$pkg is not queried")
    }
}
