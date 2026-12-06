package com.example.platformer

/**
 * Levels are drawn as text. Every row is one tile high.
 *  .  empty        #  solid ground/platform
 *  o  coin         ^  spikes
 *  E  enemy        F  goal flag
 * Rows shorter than the widest row are padded with empty tiles.
 * Ground tops sit on row 9 (the level is 11 rows tall).
 */
object Levels {

    private fun d(n: Int) = ".".repeat(n)
    private fun h(n: Int) = "#".repeat(n)

    val all: List<List<String>> = listOf(level1(), level2())

    private fun level1(): List<String> {
        val w = 60
        val ground = h(22) + d(3) + h(6) + d(3) + h(9) + d(3) + h(14)
        return listOf(
            d(w), d(w), d(w), d(w), d(w),
            d(15) + "ooo" + d(14) + "ooo" + d(16) + "ooo" + d(6),
            d(w),
            d(14) + h(5) + d(12) + h(5) + d(14) + h(5) + d(5),
            d(4) + "ooo" + d(5) + "E" + d(15) + "^^" + d(8) + "E" + d(18) + "F" + d(2),
            ground,
            ground
        )
    }

    private fun level2(): List<String> {
        val w = 66
        val ground = h(10) + d(3) + h(5) + d(3) + h(4) + d(3) + h(6) + d(3) +
            h(8) + d(3) + h(10) + d(3) + h(5)
        return listOf(
            d(w), d(w), d(w), d(w), d(w),
            d(39) + "ooo" + d(24),
            d(10) + "ooo" + d(5) + "ooo" + d(4) + "ooo" + d(38),
            d(38) + h(5) + d(23),
            d(4) + "ooo" + d(23) + "E" + d(19) + "^^" + d(3) + "E" + d(8) + "F" + d(1),
            ground,
            ground
        )
    }
}
