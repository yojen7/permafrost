package io.github.yojen7.permafrost.build

import io.github.yojen7.permafrost.build.checks.ReleaseTree
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ReleaseProvenanceTest {

    @Test
    fun aCleanTreeAndTheOfflineAdapterAreReleaseClean() {
        val head = "pluginManagement {\n        mavenCentral()\n}\nmavenCentral()\n"
        val adapted = head.replace("mavenCentral()", "mavenLocal(); mavenCentral()")
        val mode = setOf("gradlew")
        assertTrue(ReleaseTree.treeIsClean("", head, head, emptySet()))
        assertTrue(ReleaseTree.treeIsClean(" M settings.gradle.kts\n", head, adapted, emptySet()))
        assertTrue(ReleaseTree.treeIsClean(" M gradlew\n M settings.gradle.kts\n", head, adapted, mode))
        assertTrue(ReleaseTree.treeIsClean(" M gradlew\n", head, head, mode))
        assertFalse(ReleaseTree.treeIsClean(" M gradlew\n?? app/.cxx/RelWithDebInfo/arm64-v8a/build.ninja\n", head, head, mode))
        assertFalse(ReleaseTree.treeIsClean(" M gradlew\n", head, head, emptySet()))
        assertFalse(ReleaseTree.treeIsClean(" M settings.gradle.kts\n?? extra.txt\n", head, adapted, mode))
        assertFalse(ReleaseTree.treeIsClean(" M settings.gradle.kts\n", head, adapted.replace("pluginManagement", "plugins"), mode))
        assertFalse(ReleaseTree.treeIsClean(" M app/build.gradle.kts\n", head, head, mode))
        assertFalse(ReleaseTree.treeIsClean("?? settings.gradle.kts\n", head, adapted, mode))
    }

    @Test
    fun suppliedFlagsCannotOverrideGit() {
        assertTrue(ReleaseTree.matches("unknown", "clean"))
        assertTrue(ReleaseTree.matches("clean", "clean"))
        assertFalse(ReleaseTree.matches("dirty", "clean"))
        assertFalse(ReleaseTree.matches("a".repeat(40), "b".repeat(40)))
    }

    @Test
    fun releaseSelectionDoesNotDependOnCommandLineSpelling() {
        val gradle = File("build.gradle.kts").readText()
        assertFalse(gradle.contains("startParameter.taskNames"))
        assertTrue(gradle.contains("selector().withBuildType(\"release\")"))
        assertTrue(gradle.contains("checkNotNull(variant.buildConfigFields)"))
        assertTrue(gradle.contains("fields.put(\"SOURCE_COMMIT\", releaseCommit.map"))
        assertTrue(gradle.contains("fields.put(\"SOURCE_COMMIT_DATE\", releaseDate.map"))
        assertTrue(gradle.contains("dependsOn(\"verifyReleaseProvenance\")"))
        assertEquals(2, Regex("SOURCE_TREE").findAll(gradle).count())
    }
}
