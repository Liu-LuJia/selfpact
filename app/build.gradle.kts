plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

abstract class GenerateShortcutResource : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val template: RegularFileProperty

    @get:Input abstract val packageName: Property<String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction fun generate() {
        val file = outputDir.file("xml/shortcuts.xml").get().asFile
        file.parentFile.mkdirs()
        file.writeText(template.get().asFile.readText().replace("__APPLICATION_ID__", packageName.get()))
    }
}

androidComponents.onVariants { variant ->
    // ShortcutService parses intent attributes with system resources. Embed the actual package.
    val generator = tasks.register<GenerateShortcutResource>("generate${variant.name.replaceFirstChar { it.uppercase() }}ShortcutResource") {
        template.set(layout.projectDirectory.file("src/main/shortcut/shortcuts.xml"))
        packageName.set(variant.applicationId)
    }
    variant.sources.res?.addGeneratedSourceDirectory(generator, GenerateShortcutResource::outputDir)
}

android {
    namespace = "com.vera.selfpact"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = providers.gradleProperty("selfpact.testApplicationId").orElse("com.vera.selfpact").get()

        minSdk = 26
        targetSdk = 37
        versionCode = 13
        versionName = "1.6.6"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Test hosts and test-provider visibility are absent from normal debug/release deliveries.
    if (providers.gradleProperty("selfpact.testApplicationId").isPresent) {
        sourceSets.getByName("debug") {
            java.srcDir("src/apiTest/java")
            manifest.srcFile("src/apiTest/AndroidManifest.xml")
        }
    }

    buildTypes {
        release {
            optimization {
                enable = false
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {

        compose = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
