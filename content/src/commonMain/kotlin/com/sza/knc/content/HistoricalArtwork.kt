package com.sza.knc.content

/** Paths relative to knc-content, the shared packaged content root. */
data class HistoricalArtwork(
    val floorColor: String,
    val player: String,
    val kryvavitsa: String,
    val shadows: List<String>,
    val exit: String,
    val wall: String,
) {
    val paths: List<String> get() = listOf(player, kryvavitsa, exit, wall) + shadows

    fun shadowIndex(enemyId: String): Int {
        val number = enemyId.takeLastWhile { it in '0'..'9' }.toIntOrNull()
        return number?.takeIf { it > 0 }?.let { (it - 1) % shadows.size }
            ?: ((enemyId.hashCode() and Int.MAX_VALUE) % shadows.size)
    }

    companion object {
        private val original1999 = HistoricalArtwork(
            floorColor = "#00AAAA",
            player = "knc26/assets/original-1999/monster.png",
            kryvavitsa = "knc26/assets/original-1999/kryvavitsa.png",
            shadows = listOf("knc26/assets/original-1999/shadow.png"),
            exit = "knc26/assets/original-1999/exit.png",
            wall = "knc26/assets/original-1999/wall.png",
        )
        private val windows2003 = HistoricalArtwork(
            floorColor = "#FFFFFF",
            player = "knc26/assets/windows-2003/monster.gif",
            kryvavitsa = "knc26/assets/windows-2003/kryvavitsa.gif",
            shadows = (1..5).map { "knc26/assets/windows-2003/shadow-$it.gif" },
            exit = "knc26/assets/windows-2003/exit.gif",
            wall = "knc26/assets/windows-2003/wall.gif",
        )

        fun forMode(storageName: String): HistoricalArtwork? = when (storageName) {
            "ORIGINAL_1999" -> original1999
            "WINDOWS_2003" -> windows2003
            else -> null
        }
    }
}
