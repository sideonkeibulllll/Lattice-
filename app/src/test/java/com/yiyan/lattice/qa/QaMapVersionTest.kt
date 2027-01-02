package com.yiyan.lattice.qa

import com.yiyan.lattice.data.StarMapStore
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * QA 回归：星图顶层 version 字段解析（StarMapStore.topLevelVersion）。
 * 覆盖：缺省、数字、数字字符串、非法值、0/负数钳制、BOM、非对象 JSON、畸形 JSON。
 * 运行：gradlew :app:testDebugUnitTest --tests "com.yiyan.lattice.qa.QaMapVersionTest"
 */
class QaMapVersionTest {

    @Test
    fun missingVersion_defaultsToOne() {
        assertEquals(1L, StarMapStore.topLevelVersion("""{"id":"a","nodes":[]}"""))
    }

    @Test
    fun numericVersion_parsed() {
        assertEquals(3L, StarMapStore.topLevelVersion("""{"id":"a","version":3}"""))
    }

    @Test
    fun numericStringVersion_parsed() {
        assertEquals(2L, StarMapStore.topLevelVersion("""{"version":"2"}"""))
    }

    @Test
    fun invalidVersion_defaultsToOne() {
        assertEquals(1L, StarMapStore.topLevelVersion("""{"version":"abc"}"""))
        assertEquals(1L, StarMapStore.topLevelVersion("""{"version":null}"""))
    }

    @Test
    fun zeroOrNegative_clampedToOne() {
        assertEquals(1L, StarMapStore.topLevelVersion("""{"version":0}"""))
        assertEquals(1L, StarMapStore.topLevelVersion("""{"version":-5}"""))
    }

    @Test
    fun bomPrefix_handled() {
        assertEquals(7L, StarMapStore.topLevelVersion("\uFEFF{\"version\":7}"))
    }

    @Test
    fun nonObjectOrBrokenJson_defaultsToOne() {
        assertEquals(1L, StarMapStore.topLevelVersion("not json"))
        assertEquals(1L, StarMapStore.topLevelVersion("[]"))
        assertEquals(1L, StarMapStore.topLevelVersion("""{"version":3,"""))
        assertEquals(1L, StarMapStore.topLevelVersion(""))
    }
}
