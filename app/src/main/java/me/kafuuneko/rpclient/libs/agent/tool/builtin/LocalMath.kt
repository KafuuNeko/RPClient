package me.kafuuneko.rpclient.libs.agent.tool.builtin

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.random.Random

/** 掷骰结果在执行器派发之后生成，调用重试只读取已保存的结果。 */
data class DiceResult(val rolls: List<Int>, val kept: List<Int>, val modifier: Int, val total: Int)

/** 有界骰子语法，不接受代码或额外的任意修饰词。 */
object DiceNotation {
    private val mTermBoundary = Regex("(?=[+-])")
    private val mPool =
        Regex("([1-9][0-9]{0,2})?[dD]([1-9][0-9]{0,4})(?:k([hl])([1-9][0-9]{0,2}))?")
    private val mModifier = Regex("[+-]?[0-9]{1,6}")

    private data class Pool(val count: Int, val sides: Int, val keep: Int, val order: String)

    /**
     * 解析相加的骰池与带符号的整数修正，校验通过后按原顺序掷骰。
     * @param notation 支持省略骰数、保留最高或最低点数的表达式。
     * @param random 本次调用的随机源。
     * @return 各骰池汇总后的原始点数、保留点数及修正总计。
     */
    fun roll(notation: String, random: Random = Random.Default): DiceResult {
        val expression = notation.filterNot(Char::isWhitespace)
        val terms = expression.split(mTermBoundary, limit = 12).dropWhile(String::isEmpty)
        require(terms.size in 1..10) { "Invalid dice term count" }
        val pools = mutableListOf<Pool>()
        var modifier = 0
        // 先完整验证每一项及累计骰数，非法表达式不会消耗随机状态。
        for (term in terms) {
            if (mModifier.matches(term)) {
                modifier += term.toInt()
                continue
            }
            val match =
                requireNotNull(mPool.matchEntire(term.removePrefix("+"))) { "Invalid dice notation" }
            val count = match.groupValues[1].toIntOrNull() ?: 1
            val sides = match.groupValues[2].toInt()
            val keep = match.groupValues[4].toIntOrNull() ?: count
            require(sides <= 10_000 && keep <= count) { "Dice bounds exceeded" }
            pools += Pool(count, sides, keep, match.groupValues[3])
        }
        require(pools.sumOf { it.count } in 1..100) { "Dice count out of bounds" }

        // kh/kl 在各自骰池内独立选择，随后按表达式顺序汇总。
        val rolls = mutableListOf<Int>()
        val kept = mutableListOf<Int>()
        for (pool in pools) {
            val points = List(pool.count) { random.nextInt(1, pool.sides + 1) }
            rolls += points
            kept += when (pool.order) {
                "h" -> points.sortedDescending().take(pool.keep)
                "l" -> points.sorted().take(pool.keep)
                else -> points
            }
        }
        return DiceResult(rolls, kept, modifier, kept.sum() + modifier)
    }
}

/**
 * 受限算术解析器，独立于 JavaScript Regex 引擎。
 * - 递归下降处理优先级和右结合幂运算，不加载类、不访问变量或文件。
 * - 输入、深度和运算步数均有上限，非有限结果直接拒绝。
 */
object RestrictedCalculator {
    /** 计算四则、幂、括号和白名单数学函数，返回有限数值。 */
    fun calculate(expression: String): Double = Parser(expression).calculate()

    private class Parser(private val mInput: String) {
        private var mPosition = 0
        private var mSteps = 0
        private var mDepth = 0

        /** 完整消费表达式，拒绝尾随代码、非有限结果和超限输入。 */
        fun calculate(): Double {
            require(mInput.length in 1..1024) { "Invalid expression length" }
            val result = expression()
            whitespace()
            require(mPosition == mInput.length && result.isFinite()) { "Invalid arithmetic result" }
            return result
        }

        private fun expression(): Double {
            var value = term()
            while (true) value = when {
                take('+') -> checked(value + term())
                take('-') -> checked(value - term())
                else -> return value
            }
        }

        private fun term(): Double {
            var value = unary()
            while (true) value = when {
                take('*') -> checked(value * unary())
                take('/') -> checked(value / unary())
                take(
                    '%'
                ) -> checked(value % unary())

                else -> return value
            }
        }

        private fun unary(): Double = when {
            take('+') -> unaryBounded()
            take('-') -> -unaryBounded()
            else -> power()
        }

        private fun unaryBounded(): Double {
            require(++mDepth <= 32) { "Expression is too deep" }
            return unary().also { mDepth-- }
        }

        private fun power(): Double {
            val value = primary()
            if (!take('^')) return value
            require(++mDepth <= 32) { "Expression is too deep" }
            return checked(value.pow(unary())).also { mDepth-- }
        }

        private fun primary(): Double {
            require(++mSteps <= 512 && ++mDepth <= 32) { "Expression is too complex" }
            val result = when {
                take('(') -> expression().also { require(take(')')) { "Missing closing parenthesis" } }
                else -> atom()
            }
            mDepth--
            return result
        }

        private fun atom(): Double {
            // 名称只能解析白名单常量或单参数数学函数，不查找宿主变量。
            whitespace()
            val start = mPosition
            if (mPosition < mInput.length && mInput[mPosition].isLetter()) {
                while (mPosition < mInput.length && mInput[mPosition].isLetterOrDigit()) mPosition++
                val name = mInput.substring(start, mPosition).lowercase()
                if (name == "pi") return Math.PI
                if (name == "e") return Math.E
                require(take('(')) { "Function argument required" }
                val value = expression()
                require(take(')')) { "Missing closing parenthesis" }
                return checked(
                    when (name) {
                        "sqrt" -> sqrt(value)
                        "abs" -> abs(value)
                        "sin" -> sin(value)
                        "cos" -> cos(
                            value
                        )

                        "tan" -> tan(value)
                        "ln" -> ln(value)
                        "log10" -> log10(value)
                        "floor" -> floor(value)
                        "ceil" -> ceil(value)
                        "round" -> round(value)
                        else -> error("Unsupported arithmetic function")
                    }
                )
            }
            while (mPosition < mInput.length && (mInput[mPosition].isDigit() || mInput[mPosition] == '.')) mPosition++
            require(mPosition > start) { "Number required" }
            return checked(mInput.substring(start, mPosition).toDouble())
        }

        private fun checked(value: Double): Double {
            require(++mSteps <= 512 && value.isFinite()) { "Invalid arithmetic result" }
            return value
        }

        private fun take(char: Char): Boolean {
            whitespace()
            if (mPosition >= mInput.length || mInput[mPosition] != char) return false
            mPosition++
            return true
        }

        private fun whitespace() {
            while (mPosition < mInput.length && mInput[mPosition].isWhitespace()) mPosition++
        }
    }
}
