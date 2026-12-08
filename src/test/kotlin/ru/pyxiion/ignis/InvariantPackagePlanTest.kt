package ru.pyxiion.ignis

import ru.pyxiion.ignis.packages.PackageManifest
import ru.pyxiion.ignis.packages.PackagePlan
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Invariants of [PackagePlan] beyond the ones already pinned by `PackagePlanTest`: rebuild determinism, cascade
 * transitivity, duplicate-id fallout, cycle reporting, `fail` idempotency and EXT version handling.
 */
class InvariantPackagePlanTest {
    private fun m(
        id: String,
        version: String = "1.0.0",
        depends: Map<String, String> = emptyMap(),
        optional: Map<String, String> = emptyMap(),
    ): PackageManifest {
        fun obj(m: Map<String, String>) = m.entries.joinToString(",") { "\"${it.key}\":\"${it.value}\"" }
        return PackageManifest.parse(
            """{"id":"$id","version":"$version","depends":{${obj(depends)}},"optional":{${obj(optional)}}}""",
            Path.of("/pkgs/$id"),
        )
    }

    @Test
    fun `order is rebuild-stable and puts every dependency before its dependent`() {
        val manifests = listOf(
            m("top", depends = mapOf("pkg:mid" to "*")),
            m("mid", depends = mapOf("pkg:base" to "*")),
            m("base"),
            m("alpha"),
            m("zulu"),
            m("beta", optional = mapOf("pkg:alpha" to "*")),
            m("kappa", depends = mapOf("pkg:zulu" to "*")),
        )

        val first = PackagePlan.build(manifests, emptyMap())
        val second = PackagePlan.build(manifests, emptyMap())
        val reversed = PackagePlan.build(manifests.reversed(), emptyMap())

        assertEquals(first.order, second.order, "same input must give the same order")
        assertEquals(first.order, reversed.order, "input list order must not change the order")
        assertTrue(first.failures.isEmpty(), first.failures.toString())

        // Exact order pins the PriorityQueue tie-break: a package woken by its dependency can overtake an independent
        // id that sorts after it, but the queued ids are always polled smallest-first.
        assertEquals(listOf("alpha", "base", "beta", "mid", "top", "zulu", "kappa"), first.order)
        assertEquals(listOf("alpha", "base", "beta"), first.order.filter { it in setOf("alpha", "base", "beta") })

        for (manifest in manifests) {
            for (dep in manifest.dependencies) {
                val at = first.order.indexOf(dep.id)
                val dependent = first.order.indexOf(manifest.id)
                assertTrue(at >= 0 && at < dependent, "${manifest.id} must come after ${dep.id}: ${first.order}")
            }
        }
    }

    @Test
    fun `cascade is transitive over depends only and terminates on a long chain`() {
        val plan = PackagePlan.build(
            listOf(
                m("a", depends = mapOf("pkg:b" to "*")),
                m("b", depends = mapOf("pkg:c" to "*")),
                m("c"),
                m("opt", optional = mapOf("pkg:a" to "*")),
                m("free"),
            ),
            emptyMap(),
        )
        assertEquals(listOf("c", "b", "a", "free", "opt"), plan.order)
        assertTrue(plan.failures.isEmpty(), plan.failures.toString())

        val skipped = plan.fail("c", "boom")
        assertEquals(listOf("c", "b", "a"), skipped.map { it.first })
        assertEquals("boom", plan.failure("c"))
        assertEquals("dependency 'c' failed: boom", plan.failure("b"))
        assertEquals("dependency 'b' failed: dependency 'c' failed: boom", plan.failure("a"))
        assertNull(plan.failure("opt"), "an optional edge must not cascade")
        assertEquals(setOf("c", "b", "a"), plan.failures.keys)

        // Cycle-free input always terminates: 200 deep, no stack recursion in topo.
        val deep = (0 until 200).map { i ->
            val id = "p${i.toString().padStart(3, '0')}"
            if (i == 0) m(id) else m(id, depends = mapOf("pkg:p${(i - 1).toString().padStart(3, '0')}" to "*"))
        }
        val chain = PackagePlan.build(deep, emptyMap())
        assertTrue(chain.failures.isEmpty(), chain.failures.toString())
        assertEquals(200, chain.order.size)
        assertEquals("p000", chain.order.first())
        assertEquals("p199", chain.order.last())
    }

    @Test
    fun `duplicate id fails with both folders, its depends dependents fail, optional ones run`() {
        val plan = PackagePlan.build(
            listOf(
                m("dup"),
                m("needs", depends = mapOf("pkg:dup" to "*")),
                m("wants", optional = mapOf("pkg:dup" to "*")),
            ),
            emptyMap(),
            mapOf("dup" to listOf("/dirs/one/dup", "/dirs/two/dup")),
        )
        val reason = plan.failure("dup")!!
        assertTrue("/dirs/one/dup" in reason, reason)
        assertTrue("/dirs/two/dup" in reason, reason)
        assertTrue("'dup'" in reason, reason)
        assertTrue("dependency 'dup' failed" in (plan.failure("needs") ?: ""), plan.failure("needs") ?: "null")
        assertNull(plan.failure("wants"))
        assertEquals(listOf("wants"), plan.order)
    }

    @Test
    fun `findCycle reports a closed chain deterministically and skips nodes stuck behind it`() {
        val manifests = listOf(
            m("a", depends = mapOf("pkg:c" to "*")),
            m("b", depends = mapOf("pkg:c" to "*")),
            m("c", depends = mapOf("pkg:b" to "*")),
            m("solo", depends = mapOf("pkg:solo" to "*")),
        )
        val first = PackagePlan.build(manifests, emptyMap())
        val reversed = PackagePlan.build(manifests.reversed(), emptyMap())
        assertEquals(first.failures, reversed.failures, "cycle report must not depend on input order")

        assertEquals("dependency cycle: c -> b -> c", first.failure("c"))
        assertEquals("dependency cycle: c -> b -> c", first.failure("b"))
        assertEquals("dependency cycle: solo -> solo", first.failure("solo"))
        assertTrue("dependency 'c' failed" in (first.failure("a") ?: ""), first.failure("a") ?: "null")
        assertEquals(emptyList(), first.order)

        // The reported chain is closed: first and last id are the same, and no id repeats inside it.
        for (id in listOf("b", "c", "solo")) {
            val chain = first.failure(id)!!.substringAfter("dependency cycle: ").split(" -> ")
            assertEquals(chain.first(), chain.last(), first.failure(id))
            assertEquals(chain.size - 1, chain.distinct().size, first.failure(id))
        }
    }

    @Test
    fun `fail returns the id then each newly skipped dependent once and is idempotent`() {
        val plan = PackagePlan.build(
            listOf(
                m("a"),
                m("b", depends = mapOf("pkg:a" to "*")),
                m("c", depends = mapOf("pkg:b" to "*")),
                m("d", depends = mapOf("pkg:c" to "*", "pkg:b" to "*")),
            ),
            emptyMap(),
        )
        assertEquals(listOf("a", "b", "c", "d"), plan.order)

        val skipped = plan.fail("a", "boom")
        assertEquals(listOf("a", "b", "c", "d"), skipped.map { it.first })
        assertEquals(4, skipped.map { it.first }.distinct().size, "each skipped id is reported once")
        assertEquals("boom", skipped.first().second)
        assertEquals("dependency 'a' failed: boom", plan.failure("b"))
        assertEquals("dependency 'b' failed: dependency 'a' failed: boom", plan.failure("c"))
        assertTrue(plan.fail("a", "again").isEmpty(), "failing the same id twice must report nothing new")
        assertTrue(plan.fail("b", "again").isEmpty(), "an already cascaded dependent must not be reported again")
        assertEquals("boom", plan.failure("a"), "the first reason must stick")

        // A package already failed by build() has nothing new to report either.
        val preset = PackagePlan.build(listOf(m("x", depends = mapOf("pkg:ghost" to "*"))), emptyMap())
        assertTrue(preset.fail("x", "boom").isEmpty())
        assertEquals("requires pkg:ghost, which is not installed", preset.failure("x"))
    }

    @Test
    fun `ext version out of range fails while an optional missing ext still runs`() {
        val plan = PackagePlan.build(
            listOf(
                m("voiceuser", depends = mapOf("ext:voice" to ">=1.0")),
                m("needsvoice", depends = mapOf("pkg:voiceuser" to "*")),
                m("optvoice", optional = mapOf("ext:voice" to ">=9.0")),
                m("radio", optional = mapOf("ext:radio" to "*")),
                m("needsradio", depends = mapOf("pkg:radio" to "*")),
            ),
            mapOf("voice" to "0.3.2"),
        )
        assertTrue("0.3.2 is installed" in (plan.failure("voiceuser") ?: ""), plan.failure("voiceuser") ?: "null")
        assertTrue("dependency 'voiceuser' failed" in (plan.failure("needsvoice") ?: ""), plan.failure("needsvoice") ?: "null")
        assertTrue("0.3.2 is installed" in (plan.failure("optvoice") ?: ""), plan.failure("optvoice") ?: "null")
        assertNull(plan.failure("radio"), "a missing optional ext must not fail the package")
        assertNull(plan.failure("needsradio"))
        assertEquals(listOf("radio", "needsradio"), plan.order)
        assertEquals(setOf("voiceuser", "needsvoice", "optvoice"), plan.failures.keys)
    }
}
