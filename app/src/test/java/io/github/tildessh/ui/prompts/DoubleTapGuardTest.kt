package io.github.tildessh.ui.prompts

import org.junit.Assert.assertEquals
import org.junit.Test

class DoubleTapGuardTest {
    private var now = 1_000L
    private var answers = 0

    @Test fun theSecondTapDoesNotAnswerTheNextQuestion() {
        val guard = DoubleTapGuard { now }
        now += 200
        guard.answer { answers++ }
        assertEquals(0, answers)
        now += 400
        guard.answer { answers++ }
        assertEquals(1, answers)
    }
}
