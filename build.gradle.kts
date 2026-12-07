import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    kotlin("jvm") version "2.1.20"
    id("org.jetbrains.intellij.platform") version "2.9.0"
}

group = "com.custompush"
version = "1.2.0"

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
            push options stored in IDE settings. Stacked MRs chain each merge request target
            to the previous branch, so stacked groups are pushed oldest to newest while every
            MR shows only its own diff.</p>
        """.trimIndent()

        changeNotes = """
            <p><b>1.2.0 — stacked merge requests</b></p>
            <ul>
              <li>New <b>Stacked MRs</b> toggle: groups are pushed oldest to newest, the oldest targets the base branch, and each next MR targets the previous group's branch.</li>
              <li>Each stacked MR gets its own <code>merge_request.target</code>, overriding a global target while keeping every other push option.</li>
              <li>The dialog previews the full MR chain before pushing; branches still keep their ancestors, only the MR targets isolate the diffs.</li>
              <li>Per-branch results show the MR target. A failed or skipped branch keeps its target, successful branches are never rolled back, and the remaining branches are reported (or continued when enabled).</li>
              <li>Warns when a group is not a contiguous stack segment, so a stacked MR cannot silently hide commits that belong to another group.</li>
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
