package io.github.tildessh.ui.home

import io.github.tildessh.data.HostSort
import io.github.tildessh.data.model.Host
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HostOrderTest {

    private fun host(name: String, lastUsed: Long = 0) = Host(name = name, hostname = "h", username = "u", lastUsed = lastUsed)

    private fun List<Host>.names() = map { it.label }

    @Test
    fun nameSortIgnoresCase() {
        val hosts = listOf(host("beta"), host("Alpha"), host("gamma"), host("Beta2"))
        assertEquals(listOf("Alpha", "beta", "Beta2", "gamma"), hosts.sortedWith(hostOrder(HostSort.NAME)).names())
    }

    @Test
    fun nameSortComparesNumbersByValue() {
        val hosts = listOf(host("web10"), host("web2"), host("web1"), host("db"))
        assertEquals(listOf("db", "web1", "web2", "web10"), hosts.sortedWith(hostOrder(HostSort.NAME)).names())
    }

    @Test
    fun nameSortUsesAddressForUnnamedHosts() {
        val unnamed = Host(hostname = "pi", username = "bob")
        val hosts = listOf(host("zeta"), unnamed, host("alpha"))
        assertEquals(listOf("alpha", "bob@pi", "zeta"), hosts.sortedWith(hostOrder(HostSort.NAME)).names())
    }

    @Test
    fun lastUsedPutsRecentFirstAndNeverUsedLastByName() {
        val hosts = listOf(host("c"), host("old", lastUsed = 100), host("a"), host("new", lastUsed = 200))
        assertEquals(listOf("new", "old", "a", "c"), hosts.sortedWith(hostOrder(HostSort.LAST_USED)).names())
    }

    @Test
    fun lastUsedTiesBreakByName() {
        val hosts = listOf(host("b", lastUsed = 5), host("a", lastUsed = 5))
        assertEquals(listOf("a", "b"), hosts.sortedWith(hostOrder(HostSort.LAST_USED)).names())
    }

    @Test
    fun naturalOrderHandlesLeadingZerosAndLongNumbers() {
        assertEquals(0, NaturalOrder.compare("node007", "node7"))
        assertTrue(NaturalOrder.compare("node99999999999999999999", "node100000000000000000000") < 0)
        assertTrue(NaturalOrder.compare("web", "web1") < 0)
        assertTrue(NaturalOrder.compare("web1a", "web1b") < 0)
    }

    @Test
    fun groupsSortAlphabeticallyWithUngroupedLast() {
        val names = listOf(null, "prod", "Dev", "test2", "test10")
        assertEquals(listOf("Dev", "prod", "test2", "test10", null), names.sortedWith(SectionOrder))
    }
}
