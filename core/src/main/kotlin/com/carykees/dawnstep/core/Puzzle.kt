package com.carykees.dawnstep.core

import kotlin.random.Random

enum class PuzzleType { MATH, MEMORY }
enum class Difficulty { EASY, MEDIUM, HARD }

sealed interface Puzzle

data class MathPuzzle(val text: String, val answer: Int) : Puzzle

/** Repeat the first [FIRST_STAGE] tiles, then one more each stage, until the whole [sequence] is done. */
data class MemoryPuzzle(val sequence: List<Int>) : Puzzle {
    companion object {
        const val TILES = 9
        const val FIRST_STAGE = 3
        const val LENGTH = 5
    }
}

fun mathPuzzle(difficulty: Difficulty, rng: Random): MathPuzzle = when (difficulty) {
    Difficulty.EASY -> {
        val a = rng.nextInt(12, 60); val b = rng.nextInt(12, 40)
        MathPuzzle("$a + $b", a + b)
    }
    Difficulty.MEDIUM -> {
        val a = rng.nextInt(3, 10); val b = rng.nextInt(12, 20); val c = rng.nextInt(11, 50)
        MathPuzzle("$a × $b + $c", a * b + c)
    }
    Difficulty.HARD -> {
        val a = rng.nextInt(12, 20); val b = rng.nextInt(13, 30); val c = rng.nextInt(21, 100)
        MathPuzzle("$a × $b − $c", a * b - c)
    }
}

fun memoryPuzzle(rng: Random): MemoryPuzzle {
    val tiles = mutableListOf<Int>()
    while (tiles.size < MemoryPuzzle.LENGTH) {
        val next = rng.nextInt(MemoryPuzzle.TILES)
        if (next != tiles.lastOrNull()) tiles += next // a double flash of one tile is hard to read
    }
    return MemoryPuzzle(tiles)
}
