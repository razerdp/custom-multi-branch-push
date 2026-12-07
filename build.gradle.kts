import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    kotlin("jvm") version "2.1.20"
    id("org.jetbrains.intellij.platform") version "2.9.0"
}

group = "com.custompush"
version = "1.0.5"

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    intellijPlatform {
        intellijIdeaCommunity("2025.2")
        bundledPlugin("Git4Idea")
        testFramework(TestFrameworkType.Platform)
    }
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:2.1.20")
}

kotlin {
    jvmToolchain(21)
}

intellijPlatform {
    buildSearchableOptions = false

    publishing {
        token = providers.gradleProperty("intellijPlatformPublishingToken")
    }

    pluginConfiguration {
        id = "com.custompush.multibranch"
        name = "Custom Multi-Branch Push"
        version = project.version.toString()

        description = """
            <p>A Git push dialog for PyCharm and IntelliJ IDEA that lists unpushed commits,
            lets you select individual commits and assign each commit (or group) to a
            different remote branch, browses the changed files of each commit in a status
            tree, opens the native diff by double-click or Ctrl+D, and supports GitLab-style
            push options stored in IDE settings.</p>
        """.trimIndent()

        changeNotes = """
            <p><b>1.0.5 — reliability fixes</b></p>
            <ul>
              <li>PUSH now validates HEAD on a background thread; the dialog stays responsive and duplicate clicks are ignored.</li>
              <li>Git stdout/stderr are capped at 64 MiB per stream; oversized output terminates the process with a clear error.</li>
              <li>File content is decoded strictly with GB18030/platform fallbacks; binary or undecodable files show a clear message instead of replacement characters.</li>
              <li>Per-commit target branches, multi-branch pushes, push options, settings and the changed-files tree remain.</li>
            </ul>
        """.trimIndent()

        vendor {
            name = "razerdp"
            url = "https://github.com/razerdp"
        }

        ideaVersion {
            sinceBuild = "252"
            untilBuild = "263.*"
        }
    }

    // Local signing only. The key and certificate must live outside the
    // repository; neither the files nor the password are committed.
    val signingDir = providers.environmentVariable("CUSTOM_PUSH_SIGNING_DIR").orNull
    if (signingDir != null) {
        signing {
            privateKeyFile = file("$signingDir/private.pem")
            certificateChainFile = file("$signingDir/cert.pem")
            password = providers.environmentVariable("CUSTOM_PUSH_SIGNING_PASSWORD")
        }
    }
}

tasks.test {
    useJUnit()
    testLogging {
        events("passed", "skipped", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showStandardStreams = false
    }
}
