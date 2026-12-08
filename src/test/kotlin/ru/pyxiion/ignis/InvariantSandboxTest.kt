package ru.pyxiion.ignis

import org.junit.jupiter.api.Assumptions.assumeTrue
import ru.pyxiion.ignis.sandbox.ModuleNames
import ru.pyxiion.ignis.sandbox.ModuleRef
import ru.pyxiion.ignis.sandbox.PathSandbox
import ru.pyxiion.ignis.sandbox.Vfs
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The implicit contracts of [ModuleNames], [PathSandbox] and [Vfs]: the closed namespace set, the segment grammar,
 * root confinement of both reads and writes, the `init.lua` ambiguity rule, and the shape of `package.path` /
 * `builtinNames`.
 */
class InvariantSandboxTest {

    private fun tmp(): Path = TestTemp.dir("ignis")

    private fun writeFile(root: Path, rel: String, text: String): Path {
        val p = root.resolve(rel)
        Files.createDirectories(p.parent)
        return Files.writeString(p, text)
    }

    /** Skips the test when the platform cannot create symlinks (root-owned Windows, unusual filesystems). */
    private fun symlink(link: Path, target: Path) {
        try {
            Files.createSymbolicLink(link, target)
        } catch (e: IOException) {
            assumeTrue(false, "filesystem rejects symlinks: ${e.message}")
        } catch (e: UnsupportedOperationException) {
            assumeTrue(false, "filesystem rejects symlinks: ${e.message}")
        }
    }

    private fun text(module: Vfs.Module): String = String(module.content, Charsets.UTF_8)

    // ---- ModuleNames: the namespace set is closed -------------------------------------------------------------

    @Test
    fun `exactly three namespaces exist and each is parsed as its own kind`() {
        assertEquals(listOf("core:", "pkg:", "ext:"), ModuleNames.NAMESPACES)
        assertEquals(ModuleRef.Core("format"), ModuleNames.parse("core:format"))
        assertEquals(ModuleRef.Pkg("arena", ""), ModuleNames.parse("pkg:arena"))
        assertEquals(ModuleRef.Ext("my_plugin-2", null), ModuleNames.parse("ext:my_plugin-2"))
    }

    @Test
    fun `an unknown namespace throws and points at the folder form`() {
        val e = assertFailsWith<IllegalArgumentException> { ModuleNames.parse("a:b") }
        val msg = e.message!!
        assertTrue("unknown namespace 'a:'" in msg, msg)
        assertTrue("core:, pkg:, ext:" in msg, msg)
        // The suggestion rewrites the colon to a dot, so `a:b` is reachable as the folder module `a/b.lua`.
        assertTrue("'a.b'" in msg, msg)
    }

    @Test
    fun `two colons are decided by the first one and land in the unknown-namespace branch`() {
        val e = assertFailsWith<IllegalArgumentException> { ModuleNames.parse("a:b:c") }
        val msg = e.message!!
        assertTrue("unknown namespace 'a:'" in msg, msg)
        assertTrue("'a.b.c'" in msg, msg)
        // An empty prefix is not a namespace either.
        val empty = assertFailsWith<IllegalArgumentException> { ModuleNames.parse(":x") }
        assertTrue("unknown namespace ':'" in empty.message!!, empty.message)
        // Inside a known namespace only the first colon is a separator: the rest is taken verbatim.
        assertEquals(ModuleRef.Core("a:b"), ModuleNames.parse("core:a:b"))
    }

    // ---- ModuleNames: the segment grammar ---------------------------------------------------------------------

    @Test
    fun `segments rejects empty segments and embedded separators`() {
        for (bad in listOf("a..b", ".a", "a.", "a/b", "a\\b", "pkg:a..b", "ext:a..b", "pkg:a/b", "a\\b\\c")) {
            assertFailsWith<IllegalArgumentException>("accepted '$bad'") { ModuleNames.parse(bad) }
        }
        val e = assertFailsWith<IllegalArgumentException> { ModuleNames.parse("a..b") }
        val msg = e.message!!
        assertTrue("bad module name 'a..b'" in msg, msg)
        assertTrue("no empty segments and no '/'" in msg, msg)
    }

    @Test
    fun `pkg ids are lowercase and cannot smuggle a slash`() {
        assertEquals(ModuleRef.Pkg("id-1_2", ""), ModuleNames.parse("pkg:id-1_2"))
        assertEquals(ModuleRef.Pkg("a1", "b/c"), ModuleNames.parse("pkg:a1.b.c"))

        val upper = assertFailsWith<IllegalArgumentException> { ModuleNames.parse("pkg:Upper") }
        assertTrue("bad id 'Upper'" in upper.message!!, upper.message)
        assertTrue("[a-z0-9_-]+" in upper.message!!, upper.message)

        // The slash is caught by the segment rule (before the id rule would see it); either way it is rejected.
        val slash = assertFailsWith<IllegalArgumentException> { ModuleNames.parse("pkg:id/with/slash") }
        assertTrue("bad module name" in slash.message!!, slash.message)
        assertFailsWith<IllegalArgumentException> { ModuleNames.parse("pkg:id-with+plus") }
    }

    @Test
    fun `core names skip segment validation`() {
        // `core:` only requires a non-empty rest; it does not go through segments(), so `core:a/b` parses to Core("a/b")
        // and fails later as an unknown built-in, not at parse time. Documented asymmetry, not a confinement hole.
        assertEquals(ModuleRef.Core("a/b"), ModuleNames.parse("core:a/b"))
        assertEquals(ModuleRef.Core("a..b"), ModuleNames.parse("core:a..b"))

        val e = assertFailsWith<IllegalArgumentException> { ModuleNames.parse("core:") }
        assertTrue("empty module name" in e.message!!, e.message)
    }

    // ---- PathSandbox: reads stay inside the root --------------------------------------------------------------

    @Test
    fun `resolveExisting rejects parent traversal absolute paths and missing entries`() {
        val t = tmp()
        val root = Files.createDirectories(t.resolve("root"))
        Files.createDirectories(root.resolve("nested/deeper"))
        val inside = Files.writeString(root.resolve("nested/deeper/f.lua"), "x")
        Files.writeString(t.resolve("outside.txt"), "s")

        assertEquals(inside.toRealPath(), PathSandbox.resolveExisting(root, "nested/deeper/f.lua"))
        assertFailsWith<IOException> { PathSandbox.resolveExisting(root, "../outside.txt") }
        assertFailsWith<IOException> { PathSandbox.resolveExisting(root, "nested/../../outside.txt") }
        assertFailsWith<IOException> { PathSandbox.resolveExisting(root, "/etc/passwd") }
        assertFailsWith<IOException> { PathSandbox.resolveExisting(root, "missing.lua") }
    }

    @Test
    fun `resolveExisting accepts a directory while resolveFile rejects it`() {
        val t = tmp()
        val root = Files.createDirectories(t.resolve("root"))
        val dir = Files.createDirectories(root.resolve("dir"))
        Files.writeString(dir.resolve("f.lua"), "x")

        assertEquals(dir.toRealPath(), PathSandbox.resolveExisting(root, "dir"))
        val e = assertFailsWith<IOException> { PathSandbox.resolveFile(root, "dir") }
        assertTrue("'dir' is not a file" in e.message!!, e.message)
        assertEquals(dir.toRealPath().resolve("f.lua"), PathSandbox.resolveFile(root, "dir/f.lua"))
    }

    @Test
    fun `a symlink leaving the root is rejected while one staying inside is followed`() {
        val t = tmp()
        val root = Files.createDirectories(t.resolve("root"))
        val outside = Files.createDirectories(t.resolve("outside"))
        Files.writeString(outside.resolve("secret.txt"), "s")
        val inside = Files.writeString(root.resolve("inside.txt"), "i")
        symlink(root.resolve("escape"), outside)
        symlink(root.resolve("alias.txt"), root.resolve("inside.txt"))

        assertFailsWith<IOException> { PathSandbox.resolveExisting(root, "escape") }
        assertFailsWith<IOException> { PathSandbox.resolveExisting(root, "escape/secret.txt") }
        assertEquals(inside.toRealPath(), PathSandbox.resolveExisting(root, "alias.txt"))
    }

    // ---- Vfs.lookup: the ambiguity rule -----------------------------------------------------------------------

    @Test
    fun `init lua wins when both templates exist in the same root`() {
        val t = tmp()
        val root = Files.createDirectories(t.resolve("root"))
        writeFile(root, "mod.lua", "return 'file'")
        writeFile(root, "mod/init.lua", "return 'init'")

        val m = Vfs(listOf(root)).resolvePlain("mod") ?: fail("module 'mod' not found")
        assertEquals("return 'init'", text(m))
        assertEquals("@mod/init.lua", m.sourceName)
    }

    @Test
    fun `the only existing template is used and a missing module is null`() {
        val t = tmp()
        val root = Files.createDirectories(t.resolve("root"))
        writeFile(root, "single.lua", "return 'single'")
        writeFile(root, "folder/init.lua", "return 'folder'")
        val vfs = Vfs(listOf(root))

        val single = vfs.resolvePlain("single") ?: fail("module 'single' not found")
        assertEquals("return 'single'", text(single))
        assertEquals("@single.lua", single.sourceName)

        val folder = vfs.resolvePlain("folder") ?: fail("module 'folder' not found")
        assertEquals("return 'folder'", text(folder))
        assertEquals("@folder/init.lua", folder.sourceName)

        assertNull(vfs.resolvePlain("nowhere"))
    }

    @Test
    fun `an earlier root wins over a later one even when the later one is ambiguous`() {
        val t = tmp()
        val first = Files.createDirectories(t.resolve("first"))
        val second = Files.createDirectories(t.resolve("second"))
        writeFile(first, "dup/init.lua", "return 'first-init'")
        writeFile(first, "both.lua", "return 'first-both'")
        writeFile(second, "dup.lua", "return 'second-file'")
        writeFile(second, "both.lua", "return 'second-both'")
        writeFile(second, "both/init.lua", "return 'second-both-init'")
        val vfs = Vfs(listOf(first, second))

        val dup = vfs.resolvePlain("dup") ?: fail("module 'dup' not found")
        assertEquals("return 'first-init'", text(dup))
        assertEquals("@dup/init.lua", dup.sourceName)

        // The second root is never consulted, so its own ambiguity never surfaces.
        val both = vfs.resolvePlain("both") ?: fail("module 'both' not found")
        assertEquals("return 'first-both'", text(both))
        assertEquals("@both.lua", both.sourceName)

        // Roots are tried in constructor order, not sorted: reversing the list flips the answer.
        val reversed = Vfs(listOf(second, first)).resolvePlain("dup") ?: fail("module 'dup' not found")
        assertEquals("return 'second-file'", text(reversed))
    }

    @Test
    fun `lookup never follows a symlink out of its root`() {
        val t = tmp()
        val root = Files.createDirectories(t.resolve("root"))
        val outside = Files.createDirectories(t.resolve("outside"))
        Files.writeString(outside.resolve("real.lua"), "return 'outside'")
        Files.createDirectories(outside.resolve("pkgdir"))
        Files.writeString(outside.resolve("pkgdir/init.lua"), "return 'outside-init'")
        symlink(root.resolve("mod.lua"), outside.resolve("real.lua"))
        symlink(root.resolve("pkgdir"), outside.resolve("pkgdir"))
        val vfs = Vfs(listOf(root))

        assertNull(vfs.resolvePlain("mod"), "a module file symlinked outside the root is not served")
        assertNull(vfs.resolvePlain("pkgdir"), "a module folder symlinked outside the root is not served")
        assertNull(vfs.safeFile("mod.lua"))
        // A root that is itself a symlink still works: containment is checked against its real path.
        val linkedRoot = t.resolve("linked-root")
        symlink(linkedRoot, root)
        writeFile(root, "own.lua", "return 'own'")
        val own = Vfs(listOf(linkedRoot)).resolvePlain("own") ?: fail("module 'own' not found through a symlinked root")
        assertEquals("return 'own'", text(own))
    }

    // ---- Vfs.writeTarget: writes stay inside the root ---------------------------------------------------------

    @Test
    fun `writeTarget rejects traversal absolute paths and the root itself`() {
        val t = tmp()
        val root = Files.createDirectories(t.resolve("root"))
        val vfs = Vfs(listOf(root))

        for (bad in listOf("../evil.lua", "a/../../evil.lua", "..", "/etc/passwd", ".", "")) {
            assertFailsWith<IOException>("accepted '$bad'") { vfs.writeTarget(root, bad) }
        }
        // Rejection happens before any parent creation outside the root.
        assertTrue(Files.notExists(t.resolve("evil.lua")))
    }

    @Test
    fun `writeTarget accepts a nested new file and creates its parents`() {
        val t = tmp()
        val root = Files.createDirectories(t.resolve("root"))
        val target = Vfs(listOf(root)).writeTarget(root, "a/b/c.lua")

        assertEquals(root.toRealPath().resolve("a/b/c.lua"), target)
        assertTrue(Files.isDirectory(target.parent), "parent folders created")
        assertTrue(Files.notExists(target), "writeTarget does not create the file itself")
    }

    @Test
    fun `writeTarget creates a root that does not exist yet`() {
        val t = tmp()
        val root = t.resolve("gone/deep")
        val target = Vfs(listOf(root)).writeTarget(root, "x.lua")

        assertTrue(Files.isDirectory(root), "root created")
        assertEquals(root.toRealPath().resolve("x.lua"), target)
    }

    @Test
    fun `writeTarget rejects a symlinked parent that leaves the root`() {
        val t = tmp()
        val root = Files.createDirectories(t.resolve("root"))
        val outside = Files.createDirectories(t.resolve("outside"))
        symlink(root.resolve("sub"), outside)

        assertFailsWith<IOException> { Vfs(listOf(root)).writeTarget(root, "sub/f.lua") }
        assertTrue(Files.notExists(outside.resolve("f.lua")))
    }

    @Test
    fun `writeTarget creates no folder outside the root through a symlinked parent`() {
        // Regression: the pre-create containment walk (Vfs.kt:118-131) rejects a symlinked parent before
        // createDirectories can follow it, so no folder is created outside the root.
        val t = tmp()
        val root = Files.createDirectories(t.resolve("root"))
        val outside = Files.createDirectories(t.resolve("outside"))
        symlink(root.resolve("sub"), outside)

        assertFailsWith<IOException> { Vfs(listOf(root)).writeTarget(root, "sub/newdir/f.lua") }
        assertTrue(Files.notExists(outside.resolve("f.lua")), "no file is written outside the root")
        assertTrue(Files.notExists(outside.resolve("newdir")), "no folder is created outside the root")
    }

    @Test
    fun `writeTarget rejects a symlinked parent whose target does not exist yet`() {
        // Different code path: createDirectories cannot traverse a dangling link, so it throws FileAlreadyExistsException
        // (an IOException) itself. The outside folder is never created.
        val t = tmp()
        val root = Files.createDirectories(t.resolve("root"))
        val missing = t.resolve("outside/deep")
        symlink(root.resolve("sub"), missing)

        assertFailsWith<IOException> { Vfs(listOf(root)).writeTarget(root, "sub/f.lua") }
        assertTrue(Files.notExists(t.resolve("outside")), "nothing was created outside the root")
    }

    @Test
    fun `writeTarget rejects an already existing symlink that leaves the root`() {
        val t = tmp()
        val root = Files.createDirectories(t.resolve("root"))
        val outside = Files.createDirectories(t.resolve("outside"))
        Files.writeString(outside.resolve("secret.lua"), "s")
        symlink(root.resolve("target.lua"), outside.resolve("secret.lua"))

        assertFailsWith<IOException> { Vfs(listOf(root)).writeTarget(root, "target.lua") }
        assertEquals("s", Files.readString(outside.resolve("secret.lua")), "the outside file is untouched")
    }

    @Test
    fun `writeTarget tolerates an absolute path that already lies inside the root`() {
        // The KDoc says relPath "must be a plain relative path", but only confinement is enforced: an absolute path
        // whose target is inside the root is accepted. Not a sandbox hole (the result still starts with realRoot),
        // only a documented precondition that is not checked. Reported, not asserted as an error.
        val t = tmp()
        val root = Files.createDirectories(t.resolve("root"))
        val abs = root.toRealPath().resolve("inside.lua").toString()

        val target = Vfs(listOf(root)).writeTarget(root, abs)
        assertEquals(root.toRealPath().resolve("inside.lua"), target)
    }

    // ---- Vfs: package.path and builtinNames -------------------------------------------------------------------

    @Test
    fun `searchPath lists every root in order with both templates`() {
        val t = tmp()
        val first = Files.createDirectories(t.resolve("first"))
        val second = Files.createDirectories(t.resolve("second"))

        assertEquals(
            "$first/?.lua;$first/?/init.lua;$second/?.lua;$second/?/init.lua",
            Vfs(listOf(first, second)).searchPath,
        )
        assertEquals("", Vfs(emptyList()).searchPath)
    }

    @Test
    fun `builtinNames is sorted and lists ref plus every bundled module`() {
        val expected = listOf(
            "chestgui", "demo", "dialog", "display", "format", "items", "particles", "ref", "simple",
            "ui3d", "ui3d.dsl", "ui3d.geometry", "ui3d.nodes", "ui3d.panel", "ui3d.scroll", "ui3d.theme", "ui3d.widgets",
        )
        val vfs = Vfs(emptyList())

        assertEquals(expected, vfs.builtinNames)
        assertEquals(vfs.builtinNames.sorted(), vfs.builtinNames, "the list is sorted")

        for (name in expected - "ref") {
            val module = vfs.resolveCore(name) ?: fail("built-in '$name' is listed but does not resolve")
            assertTrue(module.content.isNotEmpty(), "built-in '$name' has content")
            assertTrue(module.sourceName.startsWith("@"), "built-in '$name' has a chunk name")
        }
        assertEquals("@ui3d/geometry.lua", vfs.resolveCore("ui3d.geometry")!!.sourceName)
        // `ref` is advertised so error messages list it, but it is preloaded as `package.loaded['core:ref']`,
        // not served from the resource map: resolveCore('ref') is null by design.
        assertNull(vfs.resolveCore("ref"))
        assertNull(vfs.resolveCore("ref.does.not.exist"))
    }
}
