package io.github.sevgjan.prayer

object Kosovo {
    /** Kosovo's border, simplified to within a few km (longitude, latitude). */
    private val BORDER = listOf(
        20.79 to 43.27, 21.05 to 43.13, 21.35 to 42.99, 21.58 to 42.86, 21.77 to 42.68, 21.75 to 42.43,
        21.58 to 42.24, 21.37 to 42.24, 21.12 to 42.20, 20.79 to 42.07, 20.58 to 41.86, 20.52 to 42.21,
        20.26 to 42.32, 20.03 to 42.55, 20.10 to 42.70, 20.34 to 42.89, 20.53 to 43.00, 20.66 to 43.22,
    )

    /** Whether this point is in Kosovo (ray casting against [BORDER]). */
    fun covers(latitude: Double, longitude: Double): Boolean {
        var inside = false
        BORDER.indices.forEach { i ->
            val (x1, y1) = BORDER[i]
            val (x2, y2) = BORDER[(i + 1) % BORDER.size]
            if ((y1 > latitude) != (y2 > latitude) && longitude < x1 + (latitude - y1) / (y2 - y1) * (x2 - x1)) {
                inside = !inside
            }
        }
        return inside
    }
}
