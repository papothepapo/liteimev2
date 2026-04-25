import groovy.json.JsonSlurper
import java.io.DataOutputStream
import kotlin.math.abs

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.kapt")
}

abstract class GenerateLexiconAssetsTask : DefaultTask() {
    @get:InputFiles
    abstract val sourceFiles: ConfigurableFileCollection

    @get:InputFile
    abstract val customSeedFile: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val loader = JsonSlurper()
        val sourceHitCounts = linkedMapOf<String, Int>()
        sourceFiles.files
            .sortedBy { it.name }
            .forEach { file ->
                @Suppress("UNCHECKED_CAST")
                val parsed = loader.parse(file) as List<Any?>
                val wordsInFile = linkedSetOf<String>()
                parsed.asSequence()
                    .mapNotNull { it?.toString() }
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .map { it.lowercase() }
                    .forEach(wordsInFile::add)
                wordsInFile.forEach { word ->
                    sourceHitCounts[word] = (sourceHitCounts[word] ?: 0) + 1
                }
            }

        val customSeedTerms = customSeedFile.get().asFile.readLines()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .map { it.lowercase() }
            .toSet()

        val lexiconDir = outputDir.dir("lexicon").get().asFile.apply { mkdirs() }
        val lexiconFile = lexiconDir.resolve("base.lex")
        val seedFile = lexiconDir.resolve("custom_seed.txt")

        DataOutputStream(lexiconFile.outputStream().buffered()).use { output ->
            val normalized = (sourceHitCounts.keys + customSeedTerms).sorted().mapNotNull { word ->
                val sequence = word
                    .filter { it.isLetter() }
                    .map { letter ->
                        when (letter) {
                            in 'a'..'c' -> '2'
                            in 'd'..'f' -> '3'
                            in 'g'..'i' -> '4'
                            in 'j'..'l' -> '5'
                            in 'm'..'o' -> '6'
                            in 'p'..'s' -> '7'
                            in 't'..'v' -> '8'
                            in 'w'..'z' -> '9'
                            else -> null
                        }
                    }
                    .joinToString("")
                if (sequence.isBlank()) {
                    null
                } else {
                    Triple(
                        word,
                        sequence,
                        heuristicWeight(word = word, sourceHits = sourceHitCounts[word] ?: 0),
                    )
                }
            }

            output.writeInt(normalized.size)
            normalized.forEach { (word, sequence, weight) ->
                output.writeUTF(word)
                output.writeUTF(sequence)
                output.writeInt(weight)
            }
        }

        seedFile.writeText(customSeedFile.get().asFile.readText())
    }

    private fun heuristicWeight(word: String, sourceHits: Int): Int {
        val length = word.count(Char::isLetter)
        val sourceBoost = sourceHits * 120
        val lengthBoost = (180 - abs(length - 5) * 25).coerceAtLeast(40)
        val asciiBoost = if (word.all { it in 'a'..'z' }) 20 else 0
        return sourceBoost + lengthBoost + asciiBoost
    }
}

val generateLexiconAssets by tasks.registering(GenerateLexiconAssetsTask::class) {
    sourceFiles.from(
        rootProject.layout.projectDirectory.file("dictionary-source/english-words-70.json"),
        rootProject.layout.projectDirectory.file("dictionary-source/american-words-70.json"),
        rootProject.layout.projectDirectory.file("dictionary-source/british-words-70.json"),
        rootProject.layout.projectDirectory.file("dictionary-source/australian-words-70.json"),
    )
    customSeedFile.set(rootProject.layout.projectDirectory.file("dictionary-source/custom-seed.txt"))
    outputDir.set(layout.buildDirectory.dir("generated/assets"))
}

android {
    namespace = "com.android.liteime"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.android.liteime"
        minSdk = 24
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables.useSupportLibrary = true
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = false
    }

    sourceSets {
        getByName("main").assets.srcDir(generateLexiconAssets.map { it.outputDir })
    }
}

tasks.named("preBuild") {
    dependsOn(generateLexiconAssets)
}

dependencies {
    implementation(project(":input-core"))
    implementation(project(":stt-deepgram"))
    implementation(project(":typing-core"))

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.activity:activity-ktx:1.9.1")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    kapt("androidx.room:room-compiler:2.6.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test:1.9.24")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
}
