package me.kafuuneko.rpclient.libs.agent

import kotlin.random.Random
import me.kafuuneko.rpclient.libs.agent.tool.builtin.DiceNotation
import me.kafuuneko.rpclient.libs.agent.tool.builtin.RestrictedCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 验证有界解析、优先级及异常算式，禁止以脚本引擎扩大执行权限。 */
class LocalMathTest {
    @Test
    fun arithmeticPrecedenceAndFunctions() {
        assertEquals(-4.0, RestrictedCalculator.calculate("-2^2"), 0.0)
        assertEquals(512.0, RestrictedCalculator.calculate("2^3^2"), 0.0)
        assertEquals(0.25, RestrictedCalculator.calculate("2^-2"), 0.0)
        assertEquals(7.0, RestrictedCalculator.calculate("sqrt(9)+abs(-4)"), 0.0)
        assertEquals(1.0, RestrictedCalculator.calculate("sin(pi/2)"), 0.00001)
    }

    @Test
    fun arithmeticRejectsUnboundedAndNonFiniteInput() {
        listOf(
            "1/0",
            "sqrt(-1)",
            "2^99999",
            "1+",
            "1;System.exit(0)",
            "NaN",
            "unsupported(1)", "clamp(3,1)",
            "-".repeat(40) + "1",
            "(".repeat(40) + "1" + ")".repeat(40)
        ).forEach { expression ->
            assertThrows(
                expression,
                IllegalArgumentException::class.java
            ) { RestrictedCalculator.calculate(expression) }
        }
    }

    @Test
    fun diceKeepsAndModifiersAreBounded() {
        val result = DiceNotation.roll("4d6kh3-2", Random(11))
        assertEquals(result.rolls.sortedDescending().take(3), result.kept)
        assertEquals(result.kept.sum() - 2, result.total)
        assertTrue(result.rolls.all { it in 1..6 })
        assertEquals(2, DiceNotation.roll("4d6kl2", Random(11)).kept.size)
        // 总骰数、保留数和各项语法在取随机数前一并检查。
        listOf(
            "101d6",
            "1d10001",
            "3d6kh4",
            "0d6",
            "1d0",
            "2d6++1", "1d1!", "+", "123", "70d6+31d4", "d20+1000000",
            "d6" + "+1".repeat(10),
            "1d6kh0"
        ).forEach { expression ->
            assertThrows(IllegalArgumentException::class.java) {
                DiceNotation.roll(
                    expression
                )
            }
        }
    }

    /** 多骰池分别保留点数，修正项在最后统一计入。 */
    @Test
    fun combinedDiceKeepEachPoolInOrder() {
        assertTrue(DiceNotation.roll("d20").total in 1..20)
        assertEquals(2.0, RestrictedCalculator.calculate("clamp(max(2,4,1),min(1,3),2)"), 0.0)
        assertTrue(DiceNotation.roll("d%").total in 1..100)
        assertTrue(DiceNotation.roll("4dF").rolls.all { it in -1..1 })
        assertTrue(DiceNotation.roll("d6!").rolls.size in 1..51)
        assertEquals(3, DiceNotation.roll("4d6DL").kept.size)
        assertEquals(1, DiceNotation.roll("2d20KH").kept.size)
        val subtract = DiceNotation.roll("d20-1d4", Random(5))
        assertEquals(subtract.rolls.first() - subtract.rolls.last(), subtract.total)
        val mixed = DiceNotation.roll("1d8+1d6+2-1", Random(8))
        assertEquals(2, mixed.rolls.size)
        assertEquals(mixed.rolls.sum() + 1, mixed.total)
        val kept = DiceNotation.roll("4d6kh3+1d4-2", Random(11))
        assertEquals(kept.rolls.take(4).sortedDescending().take(3) + kept.rolls.last(), kept.kept)
        assertEquals(-2, kept.modifier)
        assertEquals(kept.kept.sum() - 2, kept.total)
    }
}
