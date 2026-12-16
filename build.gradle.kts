import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    kotlin("jvm") version "2.1.20"
    id("org.jetbrains.intellij.platform") version "2.9.0"
}

group = "com.custompush"
version = "1.3.2"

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
            same-ticket commits in clean or regular pushes, defaults to clean branches
            with only one ticket's commits, uses each branch's newest selected commit
            subject as the merge request title, inserts branch-template placeholders
            from a picker in settings, browses the changed files of each commit in a
            status tree, opens the native diff by double-click or Ctrl+D, supports
            GitLab-style push options stored in IDE settings with a single-choice
            merge request target, remembers the last used push options, and warns when
            the merge request target differs from the current upstream.</p>
        """.trimIndent()

        changeNotes = """
            <p><b>1.3.2 — commit-message MR titles and Clean branches by default</b></p>
            <ul>
              <li>Merge request titles now come from the commit message instead of falling back to the source branch name on multi-commit pushes. When merge_request.create (or mr.create) is requested and no explicit merge_request.title / mr.title option is present, each target branch adds -o merge_request.title=&lt;newest selected commit subject&gt;. In a normal multi-branch push every branch uses its own tip commit subject. Explicit titles in presets or Other options always win.</li>
              <li>Clean branches (one MR per ticket) is now ticked by default in the push dialog, so pushes isolate each ticket from the remote base by default. Untick it for an individual regular push. New setting Use Clean branches (one MR per ticket) by default in Settings | Tools | Custom Push (on by default; older settings files without the field also default to on).</li>
              <li>Clean branches still need an upstream branch, a fetched remote-tracking base and a local Git 2.40+ executable; otherwise untick it for that push or disable the default in settings.</li>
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
