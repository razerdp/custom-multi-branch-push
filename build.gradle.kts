import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    kotlin("jvm") version "2.1.20"
    id("org.jetbrains.intellij.platform") version "2.9.0"
}

group = "com.custompush"
version = "1.2.3"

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
            push options stored in IDE settings with a single-choice merge request
            target, remembers the last used push options, and warns when the merge
            request target differs from the current upstream.</p>
        """.trimIndent()

        changeNotes = """
            <p><b>1.2.3 — single-choice MR target and a tidier push option layout</b></p>
            <ul>
              <li>The merge request target is now a single-choice dropdown (None plus the configured target presets) instead of several ticked options, so one push can no longer request multiple targets. The other push options remain checkboxes.</li>
              <li>The option block is rearranged into aligned rows: the Push tags / Run Git hooks / Force with lease / Clean branches toggles on one row, the MR target dropdown on its own row, and the remaining push options in a three-column grid, followed by Other options and the status line. Spacing and column widths are consistent, and the block follows the IDE light/dark theme.</li>
              <li>In clean mode the MR target dropdown is disabled, because a clean branch is always pushed to the upstream base branch.</li>
              <li>Remembered selections keep working: a target saved by an earlier version as a ticked option is restored into the dropdown.</li>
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
