import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    kotlin("jvm") version "2.1.20"
    id("org.jetbrains.intellij.platform") version "2.9.0"
}

group = "com.custompush"
version = "1.3.1"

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
            the base with only one ticket's commits, inserts branch-template
            placeholders from a picker in settings, browses the changed files of each
            commit in a status tree, opens the native diff by double-click or Ctrl+D,
            supports GitLab-style push options stored in IDE settings with a
            single-choice merge request target, remembers the last used push options,
            and warns when the merge request target differs from the current upstream.</p>
        """.trimIndent()

        changeNotes = """
            <p><b>1.3.1 — branch-template placeholder picker and clearer squash marking</b></p>
            <ul>
              <li>Settings | Tools | Custom Push: the Branch name template and Default branch name fields now have a native-macro-style + placeholder picker. It lists {user}, {author}, {baseBranch}, {group}, {shortHash} and {date}, each with a description and example. Choosing one inserts it at the caret or replaces the selected text, and the live Auto branch preview updates immediately.</li>
              <li>The placeholder catalogue is shared with the branch renderer, so the picker and naming rules cannot drift apart.</li>
              <li>Clarified squash selection: the toolbar actions are now Mark selected for squash and Clear squash marks. They only toggle per-row Squash boxes; generated commits are built when you press PUSH and confirm the preview. Local branches and original commits remain untouched.</li>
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
