import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    kotlin("jvm") version "2.1.20"
    id("org.jetbrains.intellij.platform") version "2.9.0"
}

group = "com.custompush"
version = "1.2.2"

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
            different remote branch, builds a clean branch from the base with only one
            ticket's commits, browses the changed files of each commit in a status tree,
            opens the native diff by double-click or Ctrl+D, supports GitLab-style
            push options stored in IDE settings, remembers the last used push options,
            and warns when the merge request target differs from the current upstream.</p>
        """.trimIndent()

        changeNotes = """
            <p><b>1.2.2 — remembered push options and MR target reminder</b></p>
            <ul>
              <li>The dialog remembers the last confirmed push options (tags, Git hooks, force-with-lease, selected presets and Other options) and restores them the next time it opens. PUSH saves; CANCEL leaves the history untouched. <i>Settings | Tools | Custom Push</i> has a "Remember last used push options" toggle, on by default; without history the existing defaults and presets are used.</li>
              <li>When the selected merge_request.target differs from the current branch's upstream, a friendly Continue/Cancel reminder explains the mismatch before pushing. It never blocks the push, is skipped when no target is selected, and offers "Don't ask again" (persisted). The reminder is localized in English and Chinese from the IDE locale.</li>
              <li>Clean mode uses the same remembered options; its MR target stays the upstream base, so the target reminder is not shown there.</li>
              <li>No stacked-MR behavior; the clean 1.2.1 implementation and all earlier releases are unchanged.</li>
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
