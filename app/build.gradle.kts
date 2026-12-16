import java.io.DataOutputStream
import java.util.Locale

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
        val frequencyRows = linkedMapOf<String, FrequencyRow>()
        sourceFiles.files.sortedBy { it.name }.forEach { file ->
            file.forEachLine { line ->
                val parts = line.split('\t')
                if (parts.size < 3) return@forEachLine
                val rank = parts[0].toIntOrNull() ?: return@forEachLine
                val word = normalizeWord(parts[1]) ?: return@forEachLine
                val frequency = parts[2].toLongOrNull() ?: return@forEachLine
                frequencyRows.putIfAbsent(word, FrequencyRow(rank, frequency))
            }
        }

        val customSeedTerms = customSeedFile.get().asFile.readLines()
            .asSequence()
            .mapNotNull(::normalizeWord)
            .toSet()

        val lexiconDir = outputDir.dir("lexicon").get().asFile.apply { mkdirs() }
        val lexiconFile = lexiconDir.resolve("base.lex")
        val seedFile = lexiconDir.resolve("custom_seed.txt")

        DataOutputStream(lexiconFile.outputStream().buffered()).use { output ->
            val allWords = (frequencyRows.keys + customSeedTerms)
                .distinct()
                .sortedWith(compareBy<String> { frequencyRows[it]?.rank ?: Int.MAX_VALUE }.thenBy { it })
                .mapIndexed { index, word ->
                    val row = frequencyRows[word]
                    val rank = row?.rank ?: (frequencyRows.size + index + 1)
                    val sequence = word.mapNotNull(::digitFor).joinToString("")
                    Triple(word, sequence, frequencyWeight(rank))
                }
                .filter { (_, sequence, _) -> sequence.isNotBlank() }

            output.writeInt(allWords.size)
            allWords.forEach { (word, sequence, weight) ->
                output.writeUTF(word)
                output.writeUTF(sequence)
                output.writeInt(weight)
            }
        }

        seedFile.writeText(customSeedFile.get().asFile.readText())
    }

    private data class FrequencyRow(
        val rank: Int,
        val frequency: Long,
    )

    private fun normalizeWord(raw: String): String? {
        val word = raw.trim().lowercase(Locale.US)
        return word.takeIf { it.matches(Regex("[a-z]+(?:'[a-z]+)*")) }
    }

    private fun digitFor(letter: Char): Char? = when (letter) {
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

    private fun frequencyWeight(rank: Int): Int =
        (100_000 / (rank + 10)).coerceAtLeast(1)
}

val generateLexiconAssets by tasks.registering(GenerateLexiconAssetsTask::class) {
    sourceFiles.from(
        rootProject.layout.projectDirectory.file("dictionary-source/frequency-english-50k.tsv"),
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

