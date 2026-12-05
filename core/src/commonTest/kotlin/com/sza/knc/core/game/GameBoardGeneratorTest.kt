package com.sza.knc.core.game

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GameBoardGeneratorTest {

    private val generator = GameBoardGenerator()

    @Test
    fun rcGen01_generatedBoardIsDeterministicForSameSeed() {
        val config = GameLevelConfig(
            width = 10,
            height = 10,
            shadowCount = 2,
            seed = 123L,
            gameType = GameType.SQUARE_GROWING
        )

        val first = generator.createInitialState(config)
        val second = generator.createInitialState(config)

        assertEquals(first.board, second.board)
        assertEquals(first.player, second.player)
        assertEquals(first.enemies, second.enemies)
    }

    @Test
    fun rcGen02_generatedBoardPassesCustomValidation() {
        val state = generator.createInitialState(
            GameLevelConfig(
                width = 10,
                height = 10,
                shadowCount = 3,
                seed = 99L,
                gameType = GameType.SQUARE_GROWING
            )
        )

        val result = generator.validateCustomBoard(state.board, state.player, state.enemies)

        assertTrue(result.isValid)
        val topWallCount = (0 until state.board.width).count { col ->
            state.board.cellAt(GamePosition(0, col)) == GameCell.WALL
        }
        assertTrue(topWallCount < state.board.width)
    }

    @Test
    fun rcGen03_generatedBoardUsesShadowCountAndReferenceWallDensity() {
        val state = generator.createInitialState(
            GameLevelConfig(
                width = 10,
                height = 10,
                shadowCount = 4,
                seed = 101L,
                gameType = GameType.SQUARE_GROWING
            )
        )

        val shadowCount = state.enemies.count { it.type == GameEnemyType.SHADOW }
        val wallDensity = state.board.cells.count { it == GameCell.WALL }.toDouble() / state.board.cells.size.toDouble()

        assertEquals(4, shadowCount)
        assertTrue(wallDensity >= 0.30)
        assertTrue(wallDensity <= 0.40)
    }

    @Test
    fun rcGen04_generatedBoardKeepsKryvavitsaReachableFromPlayer() {
        for (seed in 0L until 25L) {
            val state = generator.createInitialState(
                GameLevelConfig(
                    width = 12,
                    height = 12,
                    shadowCount = 3,
                    seed = seed,
                    gameType = GameType.SQUARE_GROWING
                )
            )
            val kryvavitsa = state.enemies.single { it.type == GameEnemyType.KRYVAVITSA }
            val result = generator.validateCustomBoard(state.board, state.player, state.enemies)
            assertFalse(
                result.errors.contains(GameBoardValidationError.KRYVAVITSA_NOT_REACHABLE),
                "seed $seed left Kryvavitsa at ${kryvavitsa.position} unreachable"
            )
        }
    }

    @Test
    fun rcGen05_squareGrowingMatchesFmsAGoldenBoard() {
        val state = generator.createInitialState(
            GameLevelConfig(
                width = 10,
                height = 10,
                shadowCount = 2,
                seed = 123L,
                gameType = GameType.SQUARE_GROWING
            )
        )

        assertEquals(GamePosition(6, 5), state.player.position)
        assertEquals(
            listOf(
                GameEnemy("kryvavitsa", GameEnemyType.KRYVAVITSA, GamePosition(6, 0)),
                GameEnemy("shadow_1", GameEnemyType.SHADOW, GamePosition(4, 6)),
                GameEnemy("shadow_2", GameEnemyType.SHADOW, GamePosition(8, 2))
            ),
            state.enemies
        )
        assertEquals(
            listOf(
                "....#.##..",
                "##.##.#...",
                "#.##..####",
                "#..##...#.",
                "#.#....##.",
                ".###.###.#",
                "......#...",
                "#..#...#..",
                "...E..###.",
                ".#....#..."
            ),
            state.board.toRowStrings()
        )
    }

    @Test
    fun rcGen06_squareGrowingAndRoundFixedDivergeAndMatchWearGoldenBoard() {
        val square = generator.createInitialState(
            GameLevelConfig(
                width = 10,
                height = 10,
                shadowCount = 2,
                seed = 123L,
                gameType = GameType.SQUARE_GROWING
            )
        )
        val round = generator.createInitialState(
            GameLevelConfig(
                width = 10,
                height = 10,
                shadowCount = 2,
                seed = 123L,
                gameType = GameType.ROUND_FIXED
            )
        )

        assertNotEquals(square.board.toRowStrings(), round.board.toRowStrings())
        assertEquals(GamePosition(6, 5), round.player.position)
        assertEquals(
            listOf(
                GameEnemy("kryvavitsa", GameEnemyType.KRYVAVITSA, GamePosition(5, 8)),
                GameEnemy("shadow_1", GameEnemyType.SHADOW, GamePosition(2, 8)),
                GameEnemy("shadow_2", GameEnemyType.SHADOW, GamePosition(8, 2))
            ),
            round.enemies
        )
        assertEquals(
            listOf(
                ".......###",
                "##..#..###",
                "..#.####.#",
                "....#...#.",
                ".#...#....",
                "##.#.....#",
                "..##...#..",
                ".##.......",
                ".#.E...#..",
                ".........#"
            ),
            round.board.toRowStrings()
        )
    }

    @Test
    fun roundFixedStandard12x11MatchesWearGoldenBoardWithVoidCorners() {
        val state = generator.createInitialState(
            GameLevelConfig(
                width = GameBoard.ROUND_STANDARD_WIDTH,
                height = GameBoard.ROUND_STANDARD_HEIGHT,
                shadowCount = 2,
                seed = 101L,
                gameType = GameType.ROUND_FIXED
            )
        )

        assertEquals(GameCell.VOID, state.board.cellAt(GamePosition(0, 0)))
        assertEquals(GameCell.VOID, state.board.cellAt(GamePosition(0, 1)))
        assertEquals(GameCell.VOID, state.board.cellAt(GamePosition(0, 10)))
        assertEquals(GameCell.VOID, state.board.cellAt(GamePosition(0, 11)))
        assertTrue(state.board.isFloor(state.player.position))
        assertTrue(state.enemies.all { state.board.isFloor(it.position) })
        assertEquals(GamePosition(4, 2), state.player.position)
        assertEquals(
            listOf(
                GameEnemy("kryvavitsa", GameEnemyType.KRYVAVITSA, GamePosition(7, 3)),
                GameEnemy("shadow_1", GameEnemyType.SHADOW, GamePosition(8, 0)),
                GameEnemy("shadow_2", GameEnemyType.SHADOW, GamePosition(5, 0))
            ),
            state.enemies
        )
        assertEquals(
            listOf(
                "  ..###...  ",
                " E..#...#.. ",
                ".....##..#..",
                "#.......#.#.",
                ".#.....#..##",
                "..#.#....#.#",
                ".##.....##..",
                "..#....##..#",
                ".#..#......#",
                " #.##.#...# ",
                "  ..#..##.  "
            ),
            state.board.toRowStrings()
        )
    }

    @Test
    fun roundFixedCompact10x9GeneratesWithVoidCornersIntact() {
        val state = generator.createInitialState(
            GameLevelConfig(
                width = GameBoard.ROUND_COMPACT_WIDTH,
                height = GameBoard.ROUND_COMPACT_HEIGHT,
                shadowCount = 2,
                seed = 202L,
                gameType = GameType.ROUND_FIXED
            )
        )

        assertEquals(GameCell.VOID, state.board.cellAt(GamePosition(0, 0)))
        assertEquals(GameCell.VOID, state.board.cellAt(GamePosition(0, 9)))
        assertEquals(GameCell.VOID, state.board.cellAt(GamePosition(8, 0)))
        assertEquals(GameCell.VOID, state.board.cellAt(GamePosition(8, 9)))
        assertTrue(state.board.isFloor(state.player.position))
        assertTrue(state.enemies.all { state.board.isFloor(it.position) })
    }

    @Test
    fun exhaustedBudgetReturnsNullFromTryAndThrowsFromCreate() {
        val exhausted = GameBoardGenerator(maxGenerationAttempts = 0)
        val config = GameLevelConfig(seed = 1L, gameType = GameType.ROUND_FIXED)

        assertNull(exhausted.tryCreateInitialState(config))
        assertFailsWith<IllegalStateException> {
            exhausted.createInitialState(config)
        }
    }

    @Test
    fun rcVal01_customValidationRequiresPlayerKryvavitsaAndExit() {
        val board = GameBoard.fromRows(
            "#####",
            "#...#",
            "#...#",
            "#...#",
            "#####"
        )

        val result = generator.validateCustomBoard(board, null, emptyList())

        assertFalse(result.isValid)
        assertTrue(result.errors.contains(GameBoardValidationError.MISSING_PLAYER))
        assertTrue(result.errors.contains(GameBoardValidationError.MISSING_KRYVAVITSA))
        assertTrue(result.errors.contains(GameBoardValidationError.MISSING_EXIT))
    }

    @Test
    fun rcVal01_customValidationRejectsUnreachableExit() {
        val board = GameBoard.fromRows(
            "#######",
            "#P#K..#",
            "###...#",
            "#.#.E.#",
            "#.....#",
            "#######"
        )
        val player = GameActor(GamePosition(1, 1))
        val enemies = listOf(GameEnemy("kryvavitsa", GameEnemyType.KRYVAVITSA, GamePosition(1, 3)))

        val result = generator.validateCustomBoard(board, player, enemies)

        assertFalse(result.isValid)
        assertTrue(result.errors.contains(GameBoardValidationError.EXIT_NOT_REACHABLE))
    }

    @Test
    fun rcVal01_customValidationRejectsUnreachableKryvavitsa() {
        val board = GameBoard.fromRows(
            "#######",
            "#P.#.K#",
            "#..#..#",
            "#.E#..#",
            "#..#..#",
            "#######"
        )
        val player = GameActor(GamePosition(1, 1))
        val enemies = listOf(GameEnemy("kryvavitsa", GameEnemyType.KRYVAVITSA, GamePosition(1, 5)))

        val result = generator.validateCustomBoard(board, player, enemies)

        assertFalse(result.isValid)
        assertTrue(result.errors.contains(GameBoardValidationError.KRYVAVITSA_NOT_REACHABLE))
        assertFalse(result.errors.contains(GameBoardValidationError.EXIT_NOT_REACHABLE))
    }

    @Test
    fun rcVal01_customValidationRejectsEnemyAdjacentStart() {
        val board = GameBoard.fromRows(
            "#####",
            "#PE.#",
            "#K..#",
            "#...#",
            "#####"
        )
        val player = GameActor(GamePosition(1, 1))
        val enemies = listOf(GameEnemy("kryvavitsa", GameEnemyType.KRYVAVITSA, GamePosition(2, 1)))

        val result = generator.validateCustomBoard(board, player, enemies)

        assertFalse(result.isValid)
        assertTrue(result.errors.contains(GameBoardValidationError.PLAYER_START_ADJACENT_TO_ENEMY))
        assertNotNull(result.errors)
    }
}
