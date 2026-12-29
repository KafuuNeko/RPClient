package me.kafuuneko.rpclient.libs.prompt.tool

/** 现实时间工具与剧情时间分离，短等待不能作为后台任务调度器。 */
object TimeToolPrompts {
    val Wait = ToolPromptSpec(
        description = "Pause this run for a few real seconds before continuing, for example before checking a pending job. Uses active time. No scheduling or fictional time skips.",
        parameters = objectSchema(
            "seconds" to integer(
                1,
                30
            ).copy(description = "Whole seconds, subject to the remaining run and tool time limits."),
            "reason" to string(1, 200).copy(description = "Optional purpose of this pause."),
            required = setOf("seconds"),
        ),
    )

    val GetCurrentTime = ToolPromptSpec(
        description = "Get the current real date, time, weekday, zone and UTC offset. Defaults to the device time zone.",
        parameters = objectSchema(
            "timezone" to string(
                1,
                100
            ).copy(description = "Optional time zone ID such as Asia/Shanghai or UTC."),
        ),
    )
}
