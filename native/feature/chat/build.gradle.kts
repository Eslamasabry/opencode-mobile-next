plugins { id("oc.kmp.feature") }

// S2-CHAT (plan 09 §6–§7, plan 07 §3.4/§2.5, plan 15 row S2-CHAT): the chat screen, its ViewModel
// and entry, the
// status line, find, message actions, BasicComposerHost, arrivals and the Back guard. Request files
// belong to S2-REQ.
kotlin {
    sourceSets.getByName("desktopTest").dependencies {
        implementation(libs.compose.desktop.currentos)
        implementation(project(":ui:gate")) // order 42 golden-diff cases (rb/o42)
    }
    sourceSets.commonMain.dependencies {
        implementation(project(":engine:settings"))
        implementation(project(":engine:analytics")) // feature_used for model and agent switches
        implementation(project(":engine:diagnostics")) // the developer recorder's recomposition counter
        implementation(
            project(":engine:entry")
        ) // the opencode-mobile:// session link for another phone
        implementation(project(":engine:delivery"))
        implementation(project(":engine:voice"))
        implementation(project(":engine:composer"))
        implementation(project(":engine:schedules")) // seed Send later before opening its editor
        implementation(
            project(":engine:connection")
        ) // ← engines this feature reads (public API only)
        implementation(project(":engine:transcript"))
        implementation(project(":ui:kit-chat"))
        implementation(project(":ui:kit-content")) // S24-CHAT: the picture gallery and markup
        implementation(
            project(":engine:requests")
        ) // S2-REQ: the request slot (permissions, one-question asks)
        implementation(libs.kotlinx.collections.immutable)
        implementation(libs.kotlinx.datetime)
        implementation(project(":engine:integrations-catalog"))
        implementation(project(":engine:integrations-usage")) // B-181: the composer limit strip

        implementation(project(":engine:cards")) // P12-CHAT-CARDS: the agent card slot
        implementation(
            project(":engine:agents")
        ) // P12-BUILD-AGENTS: the Continue on computer resume command
    }
}

// E20 desktop goldens (Skiko software raster): `-Poc.recordGoldens=true` writes them, otherwise they are compared.
tasks.withType<Test>().configureEach {
    systemProperty(
        "oc.goldens.dir",
        layout.projectDirectory.dir("src/desktopTest/goldens").asFile.absolutePath,
    )
    systemProperty(
        "oc.goldens.record",
        providers.gradleProperty("oc.recordGoldens").orElse("false").get(),
    )
    // The GitHub runner uploads no pictures: a recording run prints the chosen scenes' PNG bytes in its log.
    if (providers.gradleProperty("oc.recordGoldens").orElse("false").get() == "true") {
        testLogging.showStandardStreams = true
    }
}

// The capture-only suites named below write pictures for a person to look at and assert nothing of the app, and
// they took most of a plain desktopTest run. A default run leaves out exactly these: a suffix wildcard would also
// take the two suites that assert (B605ChatAutomationLabelRendersTest is B-AUTO-017's only proof in native/;
// DemoOwnQuestionRenders asserts B-428). -Poc.runRenders=true or a --tests filter on the command line asks for the
// suites. CaptureSuitesScopeTest reads the decision from the oc.renders.* properties; oc.renders.excludes holds only
// what this script added, because the root scripts exclude the picture classes from the same filter in the fast lane
// (-PskipGoldens=true). A capture-only class added later runs by default until it is listed here.
val captureOnlySuites =
    listOf(
        "B605ChatBeforeRendersTest",
        "ChatActivityRenders",
        "ChatEdgesBuildRenders",
        "ChatRootFileChipRenders",
        "ChatRunningRenders",
        "ChatTitleDirectionRenders",
        "ComputerReconnectsRenders",
        "FirstReplyAskRenders",
        "LimitCardRenders",
        "ListPaneChatRenders",
        "MessageMenuOnBubbleRenders",
        "ModelGoneWordsRenders",
        "OldAgentWaitsRenders",
        "OneStatusSlotRenders",
        "SmoothFollowScrollRenders",
        "StartPageChatFrameRenders",
        "StatusInCapsuleRenders",
        "UndoRowDoorRenders",
    )
val captureOnlyPatterns = captureOnlySuites.map { "*.$it" }
val captureSuitesByProperty = providers.gradleProperty("oc.runRenders").orNull == "true"
val taskOptionArgs: List<String> = gradle.startParameter.taskRequests.flatMap { it.args }
val captureSuitesByFilter = taskOptionArgs.any { it == "--tests" || it.startsWith("--tests=") }
tasks.named<Test>("desktopTest") {
    val excludesBefore = filter.excludePatterns.toSet()
    if (!captureSuitesByProperty && !captureSuitesByFilter) {
        filter {
            captureOnlyPatterns.forEach { pattern -> excludeTestsMatching(pattern) }
        }
    }
    systemProperty("oc.renders.property", captureSuitesByProperty.toString())
    systemProperty("oc.renders.filter", captureSuitesByFilter.toString())
    systemProperty("oc.renders.defaultExcludes", captureOnlyPatterns.joinToString(","))
    systemProperty("oc.renders.excludes", (filter.excludePatterns - excludesBefore).joinToString(","))
}

// The frame recorder for this module's UI tests (kitUiTest): mode, baseline, where findings go.
apply(from = rootProject.file("gradle/flicker.gradle"))
