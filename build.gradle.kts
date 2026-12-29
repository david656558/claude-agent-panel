plugins {
    id("org.jetbrains.kotlin.jvm") version "2.5.0"
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "io.github.david656558"
version = providers.gradleProperty("pluginVersion").get()

val installedIde = file(providers.gradleProperty("installedIde").get())

/** The author's key, kept outside of the project. Without it everything except signPlugin works. */
val signingKeys = file(System.getProperty("user.home")).resolve(".config/claude-agent-panel-signing")

repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}

dependencies {
    intellijPlatform {
        // An installed IDE saves the download of another copy.
        if (installedIde.exists()) local(installedIde) else rubymine("2026.3.2.1")
        bundledPlugin("org.jetbrains.plugins.terminal")
        bundledModule("intellij.terminal.frontend")
        bundledPlugin("com.intellij.modules.jcef")
        pluginVerifier()
        zipSigner()
    }
    testImplementation("junit:junit:4.13.2")
}

/** The plugin page in [language] without its pictures. */
fun page(language: String): Provider<String> =
    providers.fileContents(layout.projectDirectory.file("src/main/resources/about/$language/description.html")).asText
        .map { it.replace(Regex("<table.*?</table>\\n?", RegexOption.DOT_MATCHES_ALL), "") }

kotlin {
    jvmToolchain(25)
    // Without this Kotlin also overrides the platform's deprecated default methods.
    compilerOptions { jvmDefault = org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode.NO_COMPATIBILITY }
}

tasks.processResources {
    val version = project.version.toString()
    inputs.property("version", version)
    filesMatching("version.txt") { expand("version" to version) }
}

intellijPlatform {
    buildSearchableOptions = false
    instrumentCode = false
    pluginConfiguration {
        // For the store, which shows pictures of its own. In the IDE PluginPage adds the pictures.
        description = page("en").zip(page("ru")) { english, russian ->
            "$english<hr/>$russian"
        }
        ideaVersion {
            sinceBuild = "263"
            // No upper limit, so an IDE update does not switch the plugin off.
            untilBuild = provider { null }
        }
    }
    pluginVerification {
        ides {
            // For example: -PverifyIn=/opt/idea,/opt/pycharm
            val folders = providers.gradleProperty("verifyIn").orNull?.split(',')?.map(::file) ?: listOf(installedIde).filter { it.exists() }
            if (folders.isEmpty()) recommended() else folders.forEach { local(it) }
        }
    }
    signing {
        certificateChainFile = signingKeys.resolve("chain.crt")
        privateKeyFile = signingKeys.resolve("private.pem")
    }
}
