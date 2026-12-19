import groovy.json.JsonSlurper

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

/**
 * 仅保留简体中文 `zh-CN.json`，生成默认 `values` 资源并只向系统应用语言设置暴露 `zh-CN`。
 * 文案键与占位符由仓库根 `assets/i18n/zh-CN.json` 提供；空值不写出。
 */
/** assets/i18n 语言代码（JSON 文件名）↔ Android 资源限定符，资源生成与 localeFilters 共用。 */
object I18nLocales {
    private const val ONLY_LOCALE = "zh-CN"

    /** 简体中文是默认资源，所有 Android 配置只暴露 zh-CN。 */
    fun qualifier(code: String): String? {
        require(code.equals(ONLY_LOCALE, ignoreCase = true)) { "unsupported locale: $code" }
        return null
    }

    fun localeFilter(code: String): String {
        require(code.equals(ONLY_LOCALE, ignoreCase = true)) { "unsupported locale: $code" }
        // localeFilters consumes Android resource qualifiers; BCP-47 zh-CN is b+zh+CN here.
        return "b+zh+CN"
    }

    fun locales(dir: File): List<String> =
        if (dir.resolve("$ONLY_LOCALE.json").isFile) listOf(ONLY_LOCALE) else emptyList()
}

abstract class GenerateI18nResources : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val i18nDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val out = outputDir.get().asFile
        out.deleteRecursively()
        for (lang in I18nLocales.locales(i18nDir.get().asFile)) {
            val dir = I18nLocales.qualifier(lang)?.let { "values-$it" } ?: "values"
            val src = i18nDir.file("$lang.json").get().asFile
            @Suppress("UNCHECKED_CAST")
            val map = JsonSlurper().parse(src) as Map<String, Any?>
            val xml = buildString {
                append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<resources>\n")
                for ((k, v) in map) {
                    if (v !is String || (dir != "values" && v.isEmpty())) continue
                    append("    <string name=\"").append(k).append("\" formatted=\"false\">")
                        .append(escape(v)).append("</string>\n")
                }
                append("</resources>\n")
            }
            File(out, dir).apply { mkdirs() }.resolve("strings_i18n.xml").writeText(xml)
        }
    }

    private fun escape(s: String): String {
        val b = StringBuilder(s.length + 8)
        s.forEachIndexed { i, c ->
            when (c) {
                '&' -> b.append("&amp;")
                '<' -> b.append("&lt;")
                '>' -> b.append("&gt;")
                '\\' -> b.append("\\\\")
                '\'' -> b.append("\\'")
                '"' -> b.append("\\\"")
                '\n' -> b.append("\\n")
                '\t' -> b.append("\\t")
                '@', '?' -> if (i == 0) b.append('\\').append(c) else b.append(c)
                else -> b.append(c)
            }
        }
        return b.toString()
    }
}

val generateI18n = tasks.register<GenerateI18nResources>("generateI18nResources") {
    i18nDir.set(rootProject.layout.projectDirectory.dir("../../assets/i18n"))
    outputDir.set(layout.buildDirectory.dir("generated/i18n/res"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.res?.addGeneratedSourceDirectory(generateI18n, GenerateI18nResources::outputDir)
    }
}

/**
 * 发布参数（均可选；`scripts/package.sh` 与 CI 经此注入，本地开发构建无需设置）：
 *  - Gradle 属性 `fluxdown.version`：versionName（可带 `-rc.1` 之类后缀）；versionCode 由前三段派生
 *    `MAJ*1000000 + MIN*10000 + PAT*100`，与 Flutter 版 Android 同一公式，同一 applicationId 覆盖安装时单调递增；
 *  - 环境变量 `FLUXDOWN_ANDROID_KEYSTORE`（.jks 路径）/ `FLUXDOWN_ANDROID_KEYSTORE_PASSWORD` /
 *    `FLUXDOWN_ANDROID_KEY_ALIAS` / `FLUXDOWN_ANDROID_KEY_PASSWORD`：齐全时 release 用该密钥签名；全缺则 release 不签名；
 *    只给一部分直接失败，避免静默产出未签名包；
 *  - Gradle 属性 `fluxdown.splitAbi=true`：在 universal 包之外再按 ABI 拆出单 ABI 包。
 */
object Release {
    private val VERSION = Regex("""^(\d+)\.(\d+)\.(\d+)(?:-[0-9A-Za-z.]+)?$""")

    fun versionCode(versionName: String): Int {
        val match = VERSION.matchEntire(versionName)
            ?: throw GradleException("fluxdown.version 须为 X.Y.Z[-后缀]（得到 '$versionName'）")
        val (major, minor, patch) = match.destructured.toList().map(String::toInt)
        if (major > 2000 || minor > 99 || patch > 99) {
            throw GradleException("fluxdown.version 超出 versionCode 编码范围（major ≤ 2000，minor / patch ≤ 99）：$versionName")
        }
        val code = major * 1_000_000 + minor * 10_000 + patch * 100
        // Android 要求 versionCode 为正整数；0.0.0 会产出无法覆盖安装任何正式包的 APK。
        if (code <= 0) {
            throw GradleException("fluxdown.version 须大于 0.0.0（versionCode 必须为正）：$versionName")
        }
        return code
    }
}

val appVersionName: String = providers.gradleProperty("fluxdown.version").orElse("0.1.0").get()

val abiList: List<String> = providers.gradleProperty("fluxdown.abis").orElse("arm64-v8a,x86_64").get()
    .split(',').map { it.trim() }.filter { it.isNotEmpty() }

val signingEnvNames = listOf(
    "FLUXDOWN_ANDROID_KEYSTORE",
    "FLUXDOWN_ANDROID_KEYSTORE_PASSWORD",
    "FLUXDOWN_ANDROID_KEY_ALIAS",
    "FLUXDOWN_ANDROID_KEY_PASSWORD",
)

/** 齐全时为变量名 → 值；全缺为 null。 */
val releaseSigning: Map<String, String>? = run {
    val present = signingEnvNames.mapNotNull { name ->
        providers.environmentVariable(name).orNull?.takeIf { it.isNotBlank() }?.let { name to it }
    }.toMap()
    when (present.size) {
        0 -> null
        signingEnvNames.size -> present
        else -> throw GradleException("release 签名环境变量不完整，缺少：${(signingEnvNames - present.keys).joinToString()}")
    }
}

// 系统“应用语言”列表仅包含 zh-CN。
val i18nLocaleFilters = I18nLocales.locales(rootProject.file("../../assets/i18n")).map(I18nLocales::localeFilter)

android {
    namespace = "com.fluxdown.app"
    compileSdk {
        version = release(37)
    }
    // AndroidTestCase is provided by this optional SDK library on API 28+; it is not required to install the app.
    useLibrary("android.test.base", false)

    defaultConfig {
        applicationId = "com.fluxdown.app"
        testInstrumentationRunner = "android.test.InstrumentationTestRunner"
        // API 26（Android 8.0）：模糊材质 / 系统启动画面 / 字体回退链等高版本能力按 SDK_INT 分支降级（见 :fluxui FluxPerf）
        minSdk = 26
        targetSdk = 37
        versionCode = Release.versionCode(appVersionName)
        versionName = appVersionName
        // 只打包 :bridge 实际编译了 libfluxdown_mobile.so 的 ABI（JNA aar 自带 armeabi / mips 等无对应引擎库的 ABI，
        // 留着会让这些设备装得上却在加载引擎时崩溃）。与 :bridge 同源：Gradle 属性 fluxdown.abis。
        ndk {
            abiFilters += abiList
        }
    }

    splits {
        abi {
            isEnable = providers.gradleProperty("fluxdown.splitAbi").map(String::toBoolean).getOrElse(false)
            reset()
            include(*abiList.toTypedArray())
            isUniversalApk = true
        }
    }

    signingConfigs {
        releaseSigning?.let { env ->
            create("release") {
                storeFile = file(env.getValue("FLUXDOWN_ANDROID_KEYSTORE"))
                storePassword = env.getValue("FLUXDOWN_ANDROID_KEYSTORE_PASSWORD")
                keyAlias = env.getValue("FLUXDOWN_ANDROID_KEY_ALIAS")
                keyPassword = env.getValue("FLUXDOWN_ANDROID_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "island-rules.pro")
            signingConfig = signingConfigs.findByName("release")
            // 全量 R8（不用实验性的 packageScope）：packageScope 下被范围外代码引用的 kotlin 多文件门面父类
            // （如 SequencesKt__SequenceBuilderKt）保持包私有，子类却被重打包进默认包，启动即 IllegalAccessError。
            // JNA / UniFFI 绑定的保留规则在 :bridge 的 consumer-rules.pro。
            optimization {
                enable = true
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        aidl = true
    }
    androidResources {
        // 生成 localeConfig 供系统“应用语言”设置列出，仅包含 zh-CN。
        localeFilters += i18nLocaleFilters
        generateLocaleConfig = true
    }
}

dependencies {
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(project(":core"))
    implementation(project(":fluxui"))
    implementation(project(":bridge"))
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.compose.ui.tooling.preview)
    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.junit)
}
