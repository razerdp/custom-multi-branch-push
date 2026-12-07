import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    kotlin("jvm") version "2.1.20"
    id("org.jetbrains.intellij.platform") version "2.9.0"
}

group = "com.custompush"
version = "1.2.1"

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
            opens the native diff by double-click or Ctrl+D, and supports GitLab-style
            push options stored in IDE settings.</p>
        """.trimIndent()

        changeNotes = """
            <p><b>1.2.1 — clean branches for ticket MRs</b></p>
            <ul>
              <li>Re-released as 1.2.1: main now contains the clean branch implementation and no StackedPushPlan/stacked-MR behavior. The v1.2.0 tag remains a historical stacked release.</li>
              <li>Prepare clean branches: each ticket's selected commits are replayed from the base branch with three-way merges and committed with the original author and message, without checkout, worktree or history rewriting.</li>
              <li>Preview every group with its base, target branch, clean SHA and commit count before pushing; conflict groups are reported with their paths and are never pushed.</li>
              <li>Clean pushes are serial per ticket, target the base branch, request a merge request and squash, and keep the original branch and its commits untouched.</li>
              <li>Clean mode accepts only push-option free-form arguments, refuses tags, rejects merge/root commits, and uses unique anchor refs per run.</li>
              <li>Per-group push status and anchor-ref cleanup; a failed group does not roll back earlier pushes.</li>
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
