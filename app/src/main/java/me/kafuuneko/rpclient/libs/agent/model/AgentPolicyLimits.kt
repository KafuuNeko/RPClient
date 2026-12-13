package me.kafuuneko.rpclient.libs.agent.model

/** 策略各项限额使用编辑器单位；时长写入数据库时才换算为毫秒。 */
enum class AgentPolicyLimits(
    val default: Int,
    val max: Int,
    val step: Int,
    val unitScale: Int = 1
) {
    Rounds(5, 50, 1),
    Calls(20, 200, 1),
    Requests(8, 50, 1),
    Tokens(256000, 2000000, 4000),
    Seconds(180, 3600, 30, 1000),
    ToolSeconds(30, 3600, 5, 1000),
    GroupRequests(32, 500, 1),
    GroupTokens(1024000, 10000000, 16000),
    AutoBatches(3, 50, 1),
    GroupSeconds(900, 10800, 60, 1000),
    Watermark(80, 100, 1);

    val range: IntRange get() = 1..max
    val storedDefault: Long get() = default.toLong() * unitScale

    /**
     * 数据库存储值可以保留亚秒精度。
     *
     * @param value 已换算为存储单位的候选限额。
     * @return 输入是否落在当前限额允许的范围内。
     */
    fun accepts(value: Long): Boolean = value in unitScale.toLong()..(max.toLong() * unitScale)
}
