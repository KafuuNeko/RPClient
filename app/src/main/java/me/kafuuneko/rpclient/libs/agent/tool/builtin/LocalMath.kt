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
data class DiceResult(
    val rolls: List<Int>,
    val kept: List<Int>,
    val modifier: Int,
    val total: Int,
    val pools: List<DicePoolResult>
)

data class DicePoolResult(
    val notation: String,
    val sign: Int,
    val rolls: List<Int>,
    val kept: List<Int>
)

/** 有界骰子语法，不接受代码或额外的任意修饰词。 */
object DiceNotation {
    private val mTermBoundary = Regex("(?=[+-])")
    private val mPool = Regex(
        """([+-]?)([1-9][0-9]{0,2})?d(%|f|[1-9][0-9]{0,4})(!)?(?:(kh|kl|dh|dl)([1-9][0-9]{0,2})?)?""",
        RegexOption.IGNORE_CASE
    )
    private val mModifier = Regex("[+-]?[0-9]{1,6}")

    private data class Pool(
        val term: String,
        val sign: Int,
        val count: Int,
        val sides: Int,
        val explode: Boolean,
        val selection: String,
        val amount: Int
    )

    /**
     * 解析骰子表达式并在数量及面数限制内完成掷骰。
     *
     * @param notation 含骰数、面数和修正项的骰子表达式。
     * @param random 提供掷骰结果的随机源。
     * @return 各次掷骰明细和应用修正后的总点数。
     */
    fun roll(notation: String, random: Random = Random.Default): DiceResult {
        val expression = notation.filterNot(Char::isWhitespace)
        require(expression.length in 1..80)
        val terms = expression.split(mTermBoundary).filter(String::isNotEmpty)
        require(terms.size in 1..10) { "Invalid dice term count" }
        // 先验证整个表达式，避免超量骰池消耗随机数和内存。
        val pools = terms.filterNot(mModifier::matches).map(::parse)
        require(pools.sumOf { it.count } in 1..100) { "Dice count out of bounds" }
        val modifier = terms.filter(mModifier::matches).sumOf(String::toInt)
        val details = pools.map { draw(it, random) }
        val kept = details.flatMap { pool -> pool.kept.map { pool.sign * it } }
        return DiceResult(
            details.flatMap { it.rolls },
            kept,
            modifier,
            kept.sum() + modifier,
            details
        )
    }

    private fun parse(term: String): Pool {
        // 先限制骰子数量和面数，再处理可能放大掷骰次数的修饰符。
        val groups = requireNotNull(mPool.matchEntire(term)) { "Invalid dice notation" }.groupValues
        val count = groups[2].toIntOrNull() ?: 1
        val sides = when (groups[3].lowercase()) {
            "%" -> 100
            "f" -> 0
            else -> groups[3].toInt()
        }
        val explode = groups[4].isNotEmpty()
        val amount = groups[6].toIntOrNull() ?: 1
        require(sides <= 10000 && amount <= count && (!explode || sides >= 2)) { "Dice bounds exceeded" }
        return Pool(
            term,
            if (groups[1] == "-") -1 else 1,
            count,
            sides,
            explode,
            groups[5].lowercase(),
            amount
        )
    }

    private fun draw(pool: Pool, random: Random): DicePoolResult {
        val rolls = mutableListOf<Int>()
        var extra = 0
        // 每枚骰子的爆骰累计为一个候选点数，整个池最多追加 50 掷。
        val totals = List(pool.count) {
            var total = 0
            do {
                val pips = if (pool.sides == 0) random.nextInt(-1, 2) else random.nextInt(
                    1,
                    pool.sides + 1
                )
                rolls.add(pips)
                total += pips
                if (!pool.explode || pips != pool.sides || extra == 50) break
                extra++
            } while (true)
            total
        }
        val kept = when (pool.selection) {
            "kh" -> totals.sortedDescending().take(pool.amount)
            "kl" -> totals.sorted().take(pool.amount)
            "dh" -> totals.sortedDescending().drop(pool.amount)
            "dl" -> totals.sorted().drop(pool.amount)
            else -> totals
        }
        return DicePoolResult(pool.term, pool.sign, rolls, kept)
    }
}

/**
 * 受限算术解析器，独立于 JavaScript Regex 引擎。
 * - 递归下降处理优先级和右结合幂运算，不加载类、不访问变量或文件。
 * - 输入、深度和运算步数均有上限，非有限结果直接拒绝。
 */
object RestrictedCalculator {
    /**
     * 计算四则、幂、括号和白名单数学函数，返回有限数值。
     *
     * @param expression 待求值的数学表达式。
     * @return 表达式的数值结果。
     */
    fun calculate(expression: String): Double = Parser(expression).calculate()

    private class Parser(private val mInput: String) {
        private var mPosition = 0
        private var mSteps = 0
        private var mDepth = 0

        /**
         * 完整消费表达式，拒绝尾随代码、非有限结果和超限输入。
         *
         * @return 完整解析表达式得到的有限数值。
         */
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
                val values = mutableListOf(expression())
                while (take(',')) values.add(expression())
                require(take(')')) { "Missing closing parenthesis" }
                return checked(function(name, values))
            }
            while (mPosition < mInput.length && (mInput[mPosition].isDigit() || mInput[mPosition] == '.')) mPosition++
            require(mPosition > start) { "Number required" }
            return checked(mInput.substring(start, mPosition).toDouble())
        }

        private fun function(name: String, values: List<Double>): Double {
            // 仅允许内置数学函数，参数和返回值都受表达式求值边界约束。
            if (name == "min") return values.min()
            if (name == "max") return values.max()
            if (name == "clamp") {
                require(values.size == 3) { "clamp requires three arguments" }
                return values[0].coerceIn(values[1], values[2])
            }
            val value = requireNotNull(values.singleOrNull()) { "Expected one argument" }
            return when (name) {
                "sqrt" -> sqrt(value)
                "abs" -> abs(value)
                "sin" -> sin(value)
                "cos" -> cos(value)
                "tan" -> tan(value)
                "ln" -> ln(value)
                "log10" -> log10(value)
                "floor" -> floor(value)
                "ceil" -> ceil(value)
                "round" -> round(value)
                else -> throw IllegalArgumentException("Unsupported arithmetic function")
            }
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
