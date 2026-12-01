package me.kafuuneko.rpclient.libs.prompt.tool


/** 计算与骰子工具的模型说明与参数契约，文本不参与宏展开。 */
object MathToolPrompts {
    val RollDice = ToolPromptSpec(
        description = "Roll d20 or add dice pools and signed integer modifiers, e.g. 1d8+1d6+2 or 4d6kh3-1. Each pool supports kh/kl. At most 10 terms, 100 dice total and 10000 sides per die. The saved result is replayed on retry.",
        parameters = objectSchema(
            "notation" to string(1, 80),
            required = setOf("notation"),
        ),
    )

    val Calculate = ToolPromptSpec(
        description = "Evaluate bounded arithmetic: + - * / % ^, parentheses, pi, e, sqrt, abs, sin, cos, tan, ln, log10, floor, ceil, round. No code or variable access.",
        parameters = objectSchema(
            "expression" to string(1, 1024),
            required = setOf("expression"),
        ),
    )

}
