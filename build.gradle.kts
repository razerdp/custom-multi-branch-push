import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    kotlin("jvm") version "2.1.20"
    id("org.jetbrains.intellij.platform") version "2.9.0"
}

group = "com.custompush"
version = "1.3.0"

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
            different remote branch, edit each commit's author, squashes consecutive
            same-ticket commits in clean or regular pushes, builds a clean branch from
            the base with only one ticket's commits, browses the changed files of each
            commit in a status tree, opens the native diff by double-click or Ctrl+D,
            supports GitLab-style push options stored in IDE settings with a
            single-choice merge request target, remembers the last used push options,
            and warns when the merge request target differs from the current upstream.</p>
        """.trimIndent()

        changeNotes = """
            <p><b>1.3.0 — squash commits, editable authors and a branch editor fix</b></p>
            <ul>
              <li>Squash commits in both modes: a master checkbox auto-ticks every row's Squash box, with per-row and multi-row controls. Consecutive ticked commits of one ticket become one generated commit; unticked commits stay separate. Clean branches squash every ticket's generated chain; a regular push rebuilds only branches whose selected rows have a Squash tick or an author edit, previews the generated tips, and keeps original commits, refspecs and regular push options for all other branches.</li>
              <li>Editable author per row (Name &lt;email&gt;). Invalid selected authors block PUSH. Clean commits, squashed commits and regular-mode rebuilt commits use the edited author; squashed runs take the newest ticked commit's author and author date, and join full messages oldest to newest after strictly decoding each commit's declared encoding.</li>
              <li>Regular-mode rebuilt branches no longer show the ancestor warning, conflicts are reported FAILED without blocking other branches, and the existing local branch, index and working tree stay untouched.</li>
              <li>Fixed the IDE error logged as "Attempt to mutate in notification" when typing in the target branch editor.</li>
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
