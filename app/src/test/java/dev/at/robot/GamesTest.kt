package dev.at.robot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class GamesTest {

    @Test fun ticTacToeDetectsWinAndBlocksHuman() {
        val g0 = GameState.TicTacToe(board = listOf(1, 1, 0, 0, 2, 0, 0, 0, 0), waitingAt = true)
        val g1 = g0.aiMove(Random(1))
        assertEquals(2, g1.board[2]) // AT blocks immediate human win at index 2

        val winState = GameState.TicTacToe(board = listOf(1, 1, 0, 2, 2, 0, 0, 0, 0))
            .humanMove(2)!!
        assertEquals(1, winState.winner)
        assertEquals(listOf(0, 1, 2), winState.winLine)
        assertEquals(1, winState.scoreYou)
    }

    @Test fun ticTacToeVoiceParsingMapsCells() {
        assertEquals(0, GameState.TicTacToe.parseVoiceCell("top left"))
        assertEquals(4, GameState.TicTacToe.parseVoiceCell("center"))
        assertEquals(8, GameState.TicTacToe.parseVoiceCell("bottom right"))
        assertEquals(6, GameState.TicTacToe.parseVoiceCell("slot 7"))
        assertNull(GameState.TicTacToe.parseVoiceCell("hello"))
    }

    @Test fun connect4DropsWithGravityAndBlocksFour() {
        val c0 = GameState.Connect4()
        val c1 = c0.humanDrop(2)!!
        assertEquals(1, c1.board[4 * 6 + 2])
        assertTrue(c1.waitingAt)
        val c2 = c1.aiDrop(Random(1))
        assertEquals(1, c2.board.count { it == 2 })

        // Vertical threat in col 0 -> AI blocks row 1 col 0
        val b = MutableList(30) { 0 }.apply {
            this[4 * 6 + 0] = 1; this[3 * 6 + 0] = 1; this[2 * 6 + 0] = 1
        }
        val threat = GameState.Connect4(board = b, waitingAt = true).aiDrop(Random(1))
        assertEquals(2, threat.board[1 * 6 + 0])
    }

    @Test fun memoryMatchAndSimonTrackProgress() {
        val m0 = GameState.MemoryMatch(cards = listOf(0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5))
        val (m1, miss1) = m0.tap(0)
        assertEquals(false, miss1)
        val (m2, miss2) = m1.tap(1)
        assertEquals(false, miss2)
        assertEquals(setOf(0, 1), m2.matched)

        val (m3, miss3) = m2.tap(2).first.tap(4)
        assertTrue(miss3)
        assertEquals(emptyList<Int>(), m3.clearMismatch().flipped)

        val s0 = GameState.SimonPulse(sequence = listOf(2, 1), showStep = -1)
        val (s1, next1) = s0.tapPad(2)
        assertEquals(false, next1)
        val (s2, next2) = s1.tapPad(1, Random(0))
        assertTrue(next2)
        assertEquals(3, s2.sequence.size)
        assertEquals(2, s2.streak)
        val (fail, _) = GameState.SimonPulse(sequence = listOf(1), showStep = -1).tapPad(0)
        assertTrue(fail.gameOver)
        assertNotNull(fail)
    }
}
