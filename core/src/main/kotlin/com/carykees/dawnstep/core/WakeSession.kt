package com.carykees.dawnstep.core

import kotlin.random.Random

/** What must be done to silence one ringing alarm. */
data class Challenge(
    val type: PuzzleType,
    val difficulty: Difficulty,
    val rounds: Int = ROUNDS,
    val stepsPerRound: Int = STEPS_PER_ROUND,
) {
    companion object {
        const val ROUNDS = 3
        const val STEPS_PER_ROUND = 15
        const val FALLBACK_PROBLEMS = 10
        /** Used when steps can't be counted: longer and harder, and no walking. */
        val FALLBACK = Challenge(PuzzleType.MATH, Difficulty.HARD, FALLBACK_PROBLEMS, 0)
    }
}

data class Progress(val round: Int = 0, val walked: Boolean = false)

enum class Answer { CORRECT, WRONG, PARTIAL, IGNORED }

/** Rounds of "walk, then solve". A puzzle does not exist until its walk is finished. */
class WakeSession(
    val challenge: Challenge,
    start: Progress = Progress(),
    private val rng: Random = Random.Default,
) {
    var round = start.round; private set
    var steps = 0; private set
    var puzzle: Puzzle? = null; private set
    /** Memory only: how many tiles this stage asks for, and how many were repeated so far. */
    var stage = 0; private set
    var tapped = 0; private set
    /** Changes whenever a new pattern should be shown. */
    var puzzleSerial = 0; private set

    val done get() = round >= challenge.rounds
    val progress get() = Progress(round, puzzle != null)

    init {
        if (!done && (start.walked || challenge.stepsPerRound == 0)) newPuzzle()
    }

    fun step(): Boolean {
        if (done || puzzle != null) return false
        steps++
        if (steps >= challenge.stepsPerRound) newPuzzle()
        return true
    }

    fun answerMath(value: Int): Answer {
        val p = puzzle as? MathPuzzle ?: return Answer.IGNORED
        if (value != p.answer) { newPuzzle(); return Answer.WRONG }
        nextRound()
        return Answer.CORRECT
    }

    fun tapTile(tile: Int): Answer {
        val p = puzzle as? MemoryPuzzle ?: return Answer.IGNORED
        if (p.sequence[tapped] != tile) { newPuzzle(); return Answer.WRONG }
        tapped++
        if (tapped < stage) return Answer.PARTIAL
        if (stage == p.sequence.size) { nextRound(); return Answer.CORRECT }
        stage++; tapped = 0; puzzleSerial++
        return Answer.PARTIAL
    }

    private fun nextRound() {
        round++; steps = 0; puzzle = null
        if (!done && challenge.stepsPerRound == 0) newPuzzle()
    }

    private fun newPuzzle() {
        val old = puzzle
        do {
            puzzle = when (challenge.type) {
                PuzzleType.MATH -> mathPuzzle(challenge.difficulty, rng)
                PuzzleType.MEMORY -> memoryPuzzle(rng)
            }
        } while (puzzle == old)
        stage = MemoryPuzzle.FIRST_STAGE; tapped = 0; puzzleSerial++
    }
}
