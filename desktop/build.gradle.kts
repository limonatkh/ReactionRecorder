import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.21"
    id("org.jetbrains.compose") version "1.7.3"
}

group = "com.reactionrecorder.desktop"
version = "1.0.0"

kotlin { jvmToolchain(17) }

// ملفات المونتاج المشتركة: الأصل بالجوال، واللابتوب بيبنيها زي ما هي (عدّلها هناك بس)
val sharedPhoneFiles = listOf(
    "SessionClock", "SessionStore", "Wav", "Podcast", "PodEngine", "PodPlan", "PodReview", "PodLayout", "PodProject", "PodTemplate",
    "PodStudio", "PodcastAnalyzer", "PodBleed", "PodSync", "PodVoice", "RecFiles", "RenderJob", "FaceTrack", "PodMixer", "ReviewFiles",
).map { "$it.kt" }
val sharedPhoneSrc = tasks.register<Sync>("sharedPhoneSrc") {
    from("../ReactionRecorder/app/src/main/java/com/reactionrecorder") { include(sharedPhoneFiles) }
    into(layout.buildDirectory.dir("shared-phone-src/com/reactionrecorder"))
}
kotlin.sourceSets["main"].kotlin.srcDir(sharedPhoneSrc.map { layout.buildDirectory.dir("shared-phone-src") })

// جهاز وهمي للتجربة (مش جزء من البرنامج المثبّت)
sourceSets {
    create("fake") {
        kotlin.srcDir("src/fake/kotlin")
        compileClasspath += sourceSets["main"].output + sourceSets["main"].compileClasspath
        runtimeClasspath += output + compileClasspath + sourceSets["main"].runtimeClasspath
    }
    test {
        compileClasspath += sourceSets["fake"].output
        runtimeClasspath += sourceSets["fake"].output
    }
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.json:json:20240303")
    implementation("com.google.zxing:core:3.5.3")
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
    // التجارب ما بتلمس إعدادات ولا تسجيلات صاحب الجهاز
    val tmp = layout.buildDirectory.dir("test-data").get().asFile
    systemProperty("rr.sessions", File(tmp, "sessions").absolutePath)
    systemProperty("rr.settings", File(tmp, "settings").absolutePath)
}

// ./gradlew fakeDevice --args="127.0.0.1 1234 اسم"
tasks.register<JavaExec>("fakeDevice") {
    group = "verification"
    classpath = sourceSets["fake"].runtimeClasspath
    mainClass.set("com.reactionrecorder.desktop.fake.FakeDeviceKt")
    standardInput = System.`in`
}

compose.desktop {
    application {
        mainClass = "com.reactionrecorder.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "ReactionRecorder Control"
            packageVersion = "1.0.0"
            description = "ReactionRecorder control room"
            vendor = "ReactionRecorder"
            modules("java.prefs")
            windows {
                menu = true
                shortcut = true
                menuGroup = "ReactionRecorder"
                upgradeUuid = "6f1c2c1e-5b8e-4f0e-9d7a-4a3c1d2e8b71"
            }
        }
    }
}

// تجربة أوتوماتيكية على جوال حقيقي (غرفة التحكم لازم تكون مسكّرة): ./gradlew realPhoneTest --args="<adb-serial>"
tasks.register<JavaExec>("realPhoneTest") {
    group = "verification"
    classpath = sourceSets["fake"].runtimeClasspath
    mainClass.set("com.reactionrecorder.desktop.fake.RealPhoneTestKt")
    systemProperty("rr.sessions", layout.buildDirectory.dir("realtest/sessions").get().asFile.absolutePath)
}

// تجربة على جوال حقيقي: الإيقاف والعلامات وضبط مايك اللابتوب بيوصلوا للمونتاج
tasks.register<JavaExec>("handOffPhoneTest") {
    group = "verification"
    classpath = sourceSets["fake"].runtimeClasspath
    mainClass.set("com.reactionrecorder.desktop.fake.HandOffPhoneTestKt")
    systemProperty("rr.sessions", layout.buildDirectory.dir("realtest/sessions").get().asFile.absolutePath)
}
