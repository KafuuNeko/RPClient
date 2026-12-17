package me.kafuuneko.rpclient.formatting

import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties

/** 定位 Android Studio 的原生命令行入口；优先匹配锁定版本，版本不一致时发出告警并回退至本地可用安装。 */
internal class AndroidStudio private constructor(
    val home: Path,
    val command: List<String>,
    val build: String,
) {
    val javaHome: Path
        get() = home.resolve("jbr/Contents/Home").takeIf(Files::isDirectory) ?: home.resolve("jbr")

    companion object {
        fun locate(
            root: Path,
            configuredHome: String? = null,
            report: (String) -> Unit = {},
        ): AndroidStudio {
            val settings = Properties().apply {
                Files.newInputStream(root.resolve("tools/formatting/android-studio.properties"))
                    .use(::load)
            }
            val expectedBuild =
                requireNotNull(settings.getProperty("build")) { "Missing Android Studio build in version settings" }
            val explicitHome = configuredHome ?: System.getenv("ANDROID_STUDIO_HOME")
            val homes = if (explicitHome != null) {
                listOf(normalizeHome(Path.of(explicitHome)))
            } else {
                defaultHomes().map(::normalizeHome).distinct().filter { launcher(it) != null }
            }
            // 优先选用与配置锁定版本一致的安装，未命中时允许回退至唯一可用的本地安装。
            val available = homes.filter { launcher(it) != null }
            val matching = available.filter { build(it) == expectedBuild }
            val home = when {
                matching.size == 1 -> matching.single()
                matching.isEmpty() && available.size == 1 -> available.single()
                else -> throw IllegalArgumentException(
                    "Install Android Studio $expectedBuild or set ANDROID_STUDIO_HOME / -PandroidStudioHome to a valid installation. " +
                        "Found: ${homes.joinToString { "$it (${build(it) ?: "unavailable"})" }}",
                )
            }
            val actualBuild = build(home) ?: "unknown"
            if (actualBuild != expectedBuild) {
                report(
                    "Warning: Android Studio build mismatch (expected $expectedBuild, using $actualBuild at $home).",
                )
            }
            return AndroidStudio(
                home = home,
                command = requireNotNull(launcher(home)) { "No Android Studio launcher in $home" },
                build = actualBuild,
            )
        }

        /** 原生可执行文件接收参数列表，Windows 路径无需经过 cmd 的二次解释。 */
        internal fun launcher(
            home: Path,
            os: String = System.getProperty("os.name")
        ): List<String>? {
            val candidates = when {
                os.startsWith("Windows") -> listOf("bin/studio64.exe" to listOf("format"))
                os.startsWith("Mac") -> listOf(
                    "MacOS/studio" to listOf("format"),
                    "bin/format.sh" to emptyList()
                )

                else -> listOf("bin/studio.sh" to listOf("format"), "bin/format.sh" to emptyList())
            }
            return candidates.firstOrNull { Files.isRegularFile(home.resolve(it.first)) }
                ?.let { (file, args) ->
                    listOf(home.resolve(file).toString()) + args
                }
        }

        private fun normalizeHome(home: Path): Path =
            (if (Files.isDirectory(home.resolve("Contents"))) home.resolve("Contents") else home).toAbsolutePath()
                .normalize()

        private fun build(home: Path): String? =
            listOf(
                home.resolve("build.txt"),
                home.resolve("Resources/build.txt")
            ).firstOrNull(Files::isRegularFile)
                ?.let { Files.readString(it).trim() }

        private fun defaultHomes(): List<Path> {
            val user = Path.of(System.getProperty("user.home"))
            val candidates = mutableListOf<Path>()
            val directories = when {
                System.getProperty("os.name").startsWith("Windows") -> listOfNotNull(
                    System.getenv("ProgramFiles")?.let { Path.of(it, "Android") },
                    System.getenv("LOCALAPPDATA")?.let { Path.of(it, "Programs") },
                )

                System.getProperty("os.name").startsWith("Mac") -> listOf(
                    Path.of("/Applications"),
                    user.resolve("Applications")
                )

                else -> {
                    candidates += listOf(
                        Path.of("/opt/android-studio"),
                        Path.of("/usr/local/android-studio"),
                        user.resolve("android-studio")
                    )
                    emptyList()
                }
            }
            directories.filter(Files::isDirectory).forEach { directory ->
                Files.list(directory).use { entries ->
                    entries.filter { it.fileName.toString().startsWith("Android Studio") }
                        .forEach(candidates::add)
                }
            }
            return candidates
        }
    }
}
