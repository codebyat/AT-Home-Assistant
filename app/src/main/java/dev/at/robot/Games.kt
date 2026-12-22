package dev.at.robot

import kotlin.random.Random

/* Lightweight deterministic turn-based game engines for Echo Show 5 Smart Cards. */
sealed class GameState {

    data class TicTacToe(
        val board: List<Int> = List(9) { 0 }, // 0 empty, 1 human (X), 2 AT (O)
        val smartMode: Boolean = true,
        val winner: Int = 0,                 // 0 ongoing, 1 human, 2 AT, 3 draw
        val winLine: List<Int> = emptyList(),
        val scoreYou: Int = 0,
        val scoreAt: Int = 0,
        val scoreDraw: Int = 0,
        val waitingAt: Boolean = false,
    ) : GameState() {

        fun humanMove(idx: Int): TicTacToe? {
            if (idx !in 0..8 || board[idx] != 0 || winner != 0 || waitingAt) return null
            val next = board.toMutableList().apply { this[idx] = 1 }
            val (w, line) = evaluate(next)
            return when (w) {
                1 -> copy(board = next, winner = 1, winLine = line, scoreYou = scoreYou + 1, waitingAt = false)
                3 -> copy(board = next, winner = 3, winLine = emptyList(), scoreDraw = scoreDraw + 1, waitingAt = false)
                else -> copy(board = next, waitingAt = true)
            }
        }

        fun aiMove(rnd: Random = Random.Default): TicTacToe {
            if (winner != 0 || !waitingAt) return this
            val pick = if (smartMode) bestAiMove(board, rnd) else randomMove(board, rnd)
            if (pick < 0) return copy(waitingAt = false)
            val next = board.toMutableList().apply { this[pick] = 2 }
            val (w, line) = evaluate(next)
            return when (w) {
                2 -> copy(board = next, winner = 2, winLine = line, scoreAt = scoreAt + 1, waitingAt = false)
                3 -> copy(board = next, winner = 3, winLine = emptyList(), scoreDraw = scoreDraw + 1, waitingAt = false)
                else -> copy(board = next, waitingAt = false)
            }
        }

        fun resetBoard() = copy(board = List(9) { 0 }, winner = 0, winLine = emptyList(), waitingAt = false)

        companion object {
            private val LINES = listOf(
                listOf(0, 1, 2), listOf(3, 4, 5), listOf(6, 7, 8),
                listOf(0, 3, 6), listOf(1, 4, 7), listOf(2, 5, 8),
                listOf(0, 4, 8), listOf(2, 4, 6)
            )

            fun evaluate(b: List<Int>): Pair<Int, List<Int>> {
                for (l in LINES) {
                    val v = b[l[0]]
                    if (v != 0 && v == b[l[1]] && v == b[l[2]]) return v to l
                }
                return if (b.none { it == 0 }) 3 to emptyList() else 0 to emptyList()
            }

            private fun randomMove(b: List<Int>, rnd: Random): Int {
                val empty = b.indices.filter { b[it] == 0 }
                return if (empty.isEmpty()) -1 else empty.random(rnd)
            }

            private fun bestAiMove(b: List<Int>, rnd: Random): Int {
                val m = b.toMutableList()
                // Prefer center on an early move if free for varied play, else full minimax
                if (m.count { it == 0 } == 8 && m[4] == 0) return 4
                var bestScore = Int.MIN_VALUE
                val bestIdx = mutableListOf<Int>()
                for (i in 0..8) {
                    if (m[i] != 0) continue
                    m[i] = 2
                    val s = minimax(m, depth = 0, maximizing = false)
                    m[i] = 0
                    if (s > bestScore) { bestScore = s; bestIdx.clear(); bestIdx += i }
                    else if (s == bestScore) bestIdx += i
                }
                return if (bestIdx.isEmpty()) -1 else bestIdx.random(rnd)
            }

            private fun minimax(b: MutableList<Int>, depth: Int, maximizing: Boolean): Int {
                val (w, _) = evaluate(b)
                if (w == 2) return 10 - depth
                if (w == 1) return depth - 10
                if (w == 3) return 0
                var best = if (maximizing) Int.MIN_VALUE else Int.MAX_VALUE
                for (i in 0..8) {
                    if (b[i] != 0) continue
                    b[i] = if (maximizing) 2 else 1
                    val s = minimax(b, depth + 1, !maximizing)
                    b[i] = 0
                    best = if (maximizing) maxOf(best, s) else minOf(best, s)
                }
                return best
            }

            fun parseVoiceCell(raw: String): Int? {
                val t = raw.lowercase().trim().replace('-', ' ').replace(Regex("\\s+"), " ")
                return when {
                    "top left" in t || "1" == t || "slot 1" in t -> 0
                    "top center" in t || "top middle" in t || "2" == t || "slot 2" in t -> 1
                    "top right" in t || "3" == t || "slot 3" in t -> 2
                    "middle left" in t || "center left" in t || "4" == t || "slot 4" in t -> 3
                    "center" == t || "middle" == t || "middle center" in t || "5" == t || "slot 5" in t -> 4
                    "middle right" in t || "center right" in t || "6" == t || "slot 6" in t -> 5
                    "bottom left" in t || "7" == t || "slot 7" in t -> 6
                    "bottom center" in t || "bottom middle" in t || "8" == t || "slot 8" in t -> 7
                    "bottom right" in t || "9" == t || "slot 9" in t -> 8
                    else -> null
                }
            }
        }
    }

    data class Connect4(
        val cols: Int = 6,
        val rows: Int = 5,
        val board: List<Int> = List(30) { 0 }, // row * cols + col: 0 empty, 1 you, 2 AT
        val winner: Int = 0,
        val winCells: List<Int> = emptyList(),
        val scoreYou: Int = 0,
        val scoreAt: Int = 0,
        val waitingAt: Boolean = false,
    ) : GameState() {

        fun dropRow(col: Int, b: List<Int> = board): Int {
            if (col !in 0 until cols) return -1
            for (r in rows - 1 downTo 0) if (b[r * cols + col] == 0) return r
            return -1
        }

        fun humanDrop(col: Int): Connect4? {
            if (winner != 0 || waitingAt) return null
            val r = dropRow(col)
            if (r < 0) return null
            val next = board.toMutableList().apply { this[r * cols + col] = 1 }
            val (w, line) = findFour(next)
            return when (w) {
                1 -> copy(board = next, winner = 1, winCells = line, scoreYou = scoreYou + 1, waitingAt = false)
                3 -> copy(board = next, winner = 3, winCells = emptyList(), waitingAt = false)
                else -> copy(board = next, waitingAt = true)
            }
        }

        fun aiDrop(rnd: Random = Random.Default): Connect4 {
            if (winner != 0 || !waitingAt) return this
            val col = chooseAiCol(rnd)
            if (col < 0) return copy(waitingAt = false)
            val r = dropRow(col)
            val next = board.toMutableList().apply { this[r * cols + col] = 2 }
            val (w, line) = findFour(next)
            return when (w) {
                2 -> copy(board = next, winner = 2, winCells = line, scoreAt = scoreAt + 1, waitingAt = false)
                3 -> copy(board = next, winner = 3, winCells = emptyList(), waitingAt = false)
                else -> copy(board = next, waitingAt = false)
            }
        }

        private fun chooseAiCol(rnd: Random): Int {
            val valid = (0 until cols).filter { dropRow(it) >= 0 }
            if (valid.isEmpty()) return -1
            // 1. Immediate win
            for (c in valid) {
                val r = dropRow(c); val b = board.toMutableList().apply { this[r * cols + c] = 2 }
                if (findFour(b).first == 2) return c
            }
            // 2. Immediate block
            for (c in valid) {
                val r = dropRow(c); val b = board.toMutableList().apply { this[r * cols + c] = 1 }
                if (findFour(b).first == 1) return c
            }
            // 3. Avoid letting human win right above us + prefer center
            val safe = valid.filter { c ->
                val r = dropRow(c)
                if (r <= 0) true else {
                    val b = board.toMutableList().apply { this[r * cols + c] = 2; this[(r - 1) * cols + c] = 1 }
                    findFour(b).first != 1
                }
            }
            val pool = if (safe.isNotEmpty()) safe else valid
            return pool.minByOrNull { kotlin.math.abs(it - 2.5) + rnd.nextDouble() * 0.4 } ?: pool.first()
        }

        fun findFour(b: List<Int> = board): Pair<Int, List<Int>> {
            val dirs = listOf(1 to 0, 0 to 1, 1 to 1, 1 to -1)
            for (r in 0 until rows) for (c in 0 until cols) {
                val v = b[r * cols + c]
                if (v == 0) continue
                for ((dc, dr) in dirs) {
                    val cells = (0..3).mapNotNull { k ->
                        val cc = c + k * dc; val rr = r + k * dr
                        if (cc in 0 until cols && rr in 0 until rows && b[rr * cols + cc] == v) rr * cols + cc else null
                    }
                    if (cells.size == 4) return v to cells
                }
            }
            return if (b.none { it == 0 }) 3 to emptyList() else 0 to emptyList()
        }

        fun resetBoard() = copy(board = List(cols * rows) { 0 }, winner = 0, winCells = emptyList(), waitingAt = false)
    }

    data class MemoryMatch(
        val cards: List<Int> = createDeck(), // 12 items: pairs 0..5
        val flipped: List<Int> = emptyList(),
        val matched: Set<Int> = emptySet(),
        val moves: Int = 0,
        val bestMoves: Int = 0,
        val locked: Boolean = false,
    ) : GameState() {
        val completed: Boolean get() = matched.size == cards.size

        fun tap(idx: Int): Pair<MemoryMatch, Boolean> { // Boolean = mismatch needs delayed unflip
            if (locked || idx !in cards.indices || idx in matched || idx in flipped) return this to false
            val f = flipped + idx
            if (f.size < 2) return copy(flipped = f) to false
            val movesNow = moves + 1
            return if (cards[f[0]] == cards[f[1]]) {
                val m = matched + f[0] + f[1]
                val best = if (m.size == cards.size && (bestMoves == 0 || movesNow < bestMoves)) movesNow else bestMoves
                copy(flipped = emptyList(), matched = m, moves = movesNow, bestMoves = best, locked = false) to false
            } else {
                copy(flipped = f, moves = movesNow, locked = true) to true
            }
        }

        fun clearMismatch() = copy(flipped = emptyList(), locked = false)
        fun reset(rnd: Random = Random.Default) = copy(cards = createDeck(rnd), flipped = emptyList(), matched = emptySet(), moves = 0, locked = false)

        companion object {
            fun createDeck(rnd: Random = Random.Default): List<Int> =
                ((0..5).toList() + (0..5).toList()).shuffled(rnd)
        }
    }

    data class SimonPulse(
        val sequence: List<Int> = listOf(0),
        val userPos: Int = 0,
        val showStep: Int = 0,      // >= 0 during playback, -1 when player's turn
        val activePad: Int = -1,    // currently lit pad 0..3
        val streak: Int = 0,
        val bestStreak: Int = 0,
        val gameOver: Boolean = false,
    ) : GameState() {

        fun tapPad(pad: Int, rnd: Random = Random.Default): Pair<SimonPulse, Boolean> { // Boolean = start next playback
            if (gameOver || showStep >= 0 || pad !in 0..3) return this to false
            if (pad != sequence[userPos]) {
                return copy(activePad = pad, gameOver = true, showStep = -1) to false
            }
            val nextPos = userPos + 1
            if (nextPos < sequence.size) {
                return copy(activePad = pad, userPos = nextPos) to false
            }
            val newStreak = sequence.size
            val nextSeq = sequence + rnd.nextInt(4)
            return copy(
                sequence = nextSeq,
                userPos = 0,
                showStep = 0,
                activePad = -1,
                streak = newStreak,
                bestStreak = maxOf(bestStreak, newStreak),
            ) to true
        }

        fun restart(rnd: Random = Random.Default) = SimonPulse(sequence = listOf(rnd.nextInt(4)), showStep = 0, bestStreak = bestStreak)
    }
}
