import java.util.Properties
import javax.inject.Inject
import org.gradle.process.ExecOperations

val versions = Properties().apply { rootProject.file("versions.properties").inputStream().use { load(it) } }
/** local.properties is git-ignored: it holds the SDK path, the GIPHY key and the release-key settings of this machine. */
val localProps = Properties().apply { rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }
fun secret(prop: String, env: String): String? = localProps.getProperty(prop) ?: System.getenv(env)?.takeIf { it.isNotEmpty() }

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
// "What's new" on the About page: this build's notes, copied in as an asset (read when Gradle starts, like the versions)
val notesDir = layout.buildDirectory.dir("generated/notes").get().asFile.also { d ->
    d.mkdirs(); rootProject.file("BUILD_NOTES.md").copyTo(File(d, "whats_new.md"), overwrite = true)
}

/**
 * Builds lex_<lang>.bin (the word lists the keyboard maps into memory) from tools/lexicon/data, with the :lexgen tool.
 * An edition can replace a list file by file in app/src/<edition>/lexicon.
 */
abstract class GenLex : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:Classpath abstract val tool: ConfigurableFileCollection
    @get:OutputDirectory abstract val out: DirectoryProperty
    @get:Inject abstract val exec: ExecOperations
    @TaskAction fun run() {
        out.get().asFile.listFiles()?.forEach { it.delete() }
        exec.javaexec {
            classpath = tool
            mainClass.set("LexGenKt")
            maxHeapSize = "2g"
            args(listOf(out.get().asFile.path) + sources.files.map { it.path })
        }
    }
}
val lexgen: Configuration by configurations.creating
android {
    sourceSets["main"].assets.srcDir(notesDir)
    namespace = "com.glass.keyboard"
    compileSdk = 35
    buildFeatures { buildConfig = true }
    defaultConfig {
        applicationId = "com.glass.keyboard"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "1"
        // phones only: x86_64 (emulators, Chromebooks) would add ~17 MB to every download
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
        // GIF search key: local.properties (giphy.key) or the GIPHY_API_KEY secret on GitHub; never in git.
        buildConfigField("String", "GIPHY_KEY", "\"${secret("giphy.key", "GIPHY_API_KEY") ?: ""}\"")
    }
    // The release key is never in git. Locally it comes from local.properties (release.storeFile, release.storePassword,
    // release.keyAlias, release.keyPassword); on GitHub from the KEYSTORE_* secrets. Without it a release build is left
    // unsigned and the workflow stops, instead of signing with some other key that could not update the installed app.
    val releaseStore = secret("release.storeFile", "KEYSTORE_PATH")
    signingConfigs {
        if (releaseStore != null) create("release") {
            storeFile = file(releaseStore)
            storePassword = secret("release.storePassword", "KEYSTORE_PASSWORD")
            keyAlias = secret("release.keyAlias", "KEY_ALIAS")
            keyPassword = secret("release.keyPassword", "KEY_PASSWORD")
        }
    }
    // Two editions of the same keyboard; they install side by side.
    flavorDimensions += "edition"
    productFlavors {
        // V: the owner's own edition. Its own words live in app/src/v2/lexicon, which is git-ignored; it is never published.
        create("v2") {
            dimension = "edition"
            versionCode = versions.getProperty("v2Code").toInt()
            versionName = versions.getProperty("v2Name")
            // the GIF key can be typed into the app once (kept encrypted on the phone)
            buildConfigField("boolean", "USER_GIPHY_KEY", "true")
            buildConfigField("boolean", "UPDATES", "false")   // never published: no update check
            buildConfigField("int", "BUILD", "0")
            // your own words (from SwiftKey) are kept as they are: swear words are offered unless you turn blocking on
            buildConfigField("boolean", "BLOCK_OFFENSIVE", "false")
        }
        // Build: the edition for users, published on GitHub. Public word lists only.
        create("public") {
            dimension = "edition"
            applicationIdSuffix = ".build"
            // The Builds were renumbered from 1 after Build 13: Android only installs a higher versionCode over an older one,
            // so the versionCode stays ahead of the old Builds (1-13) while the name and the release tag start again at 1.
            versionCode = 100 + versions.getProperty("buildNumber").toInt()
            versionName = "Build " + versions.getProperty("buildNumber")
            buildConfigField("int", "BUILD", versions.getProperty("buildNumber"))
            buildConfigField("boolean", "USER_GIPHY_KEY", "false")
            buildConfigField("boolean", "UPDATES", "true")    // updates from the GitHub releases
            buildConfigField("boolean", "BLOCK_OFFENSIVE", "true")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            isDebuggable = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
    }
    androidResources { noCompress += listOf("txt", "json") }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Robolectric downloads Android's own library for the keyboard tests; a machine may point it at a Maven mirror
        // (robolectric.repo in local.properties). GitHub uses Maven Central as usual.
        unitTests.all { t ->
            localProps.getProperty("robolectric.repo")?.let { t.systemProperty("robolectric.dependency.repo.url", it) }
            // README pictures: ./gradlew testPublicReleaseUnitTest --tests '*ScreenshotsTest*' -Pscreenshots
            if (project.hasProperty("screenshots")) t.systemProperty("screenshots", rootProject.file("docs").path)
            if (project.hasProperty("review")) t.systemProperty("review", project.property("review").toString())
            // speed and memory of the dictionary: ./gradlew testPublicReleaseUnitTest --tests '*BenchmarkTest*' -Pbench
            if (project.hasProperty("bench")) { t.systemProperty("bench", "1"); t.testLogging.showStandardStreams = true }
        }
    }
    lint {
        // the existing warnings are recorded once in lint-baseline.xml; anything new fails the build
        baseline = file("lint-baseline.xml")
        abortOnError = true
        checkReleaseBuilds = false
    }
}
androidComponents {
    onVariants { v ->
        val name = "genLex" + v.flavorName.orEmpty().replaceFirstChar { it.uppercase() }
        if (name !in tasks.names) tasks.register<GenLex>(name) {
            sources.from(rootProject.file("tools/lexicon/data"), file("src/${v.flavorName}/lexicon"))
            tool.from(lexgen)
        }
        val gen = tasks.named<GenLex>(name)
        v.sources.assets?.addGeneratedSourceDirectory(gen, GenLex::out)
        // the plain JVM tests map the same files (TestDicts)
        tasks.withType<Test>().matching { it.name == "test${v.name.replaceFirstChar { c -> c.uppercase() }}UnitTest" }.configureEach {
            dependsOn(gen)
            jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-DlexDir=" + gen.get().out.get().asFile.path) })
        }
    }
}
dependencies {
    lexgen(project(path = ":lexgen", configuration = "runtimeElements"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("com.google.mlkit:translate:17.0.3")
    // styles for the autofill service's inline suggestions (passwords, cards, addresses) shown in the keyboard
    implementation("androidx.autofill:autofill:1.1.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
}
