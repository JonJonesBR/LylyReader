import java.util.Properties
import java.io.FileInputStream

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.ksp)
    alias(libs.plugins.chaquopy)
    alias(libs.plugins.detekt)
}

val keystorePropsFile = rootProject.file("release.properties")
val keystoreProps = Properties()

val hasValidSigningProps = keystorePropsFile.exists().also { exists ->
    if (exists) {
        FileInputStream(keystorePropsFile).use { keystoreProps.load(it) }
    }
}.let {
    listOf("storeFile", "storePassword",
            "keyAlias", "keyPassword").all { key ->
        keystoreProps[key] != null
    }
}

// Caminho (variável de ambiente) de um .properties com storeFile/storePassword/keyAlias/keyPassword
// da chave fixa do debug. No CI é montado a partir de segredos; localmente fica em ~/.lylyreader-keys.
val debugSigningProps = Properties()
val hasDebugSigningProps = System.getenv("LYLY_DEBUG_SIGNING_PROPS")
    ?.let { File(it) }
    ?.takeIf { it.isFile }
    ?.also { arquivo -> FileInputStream(arquivo).use { debugSigningProps.load(it) } }
    ?.let {
        listOf("storeFile", "storePassword", "keyAlias", "keyPassword").all { chave ->
            debugSigningProps[chave] != null && File(debugSigningProps["storeFile"] as String).isFile
        }
    } ?: false

val versionCodeOverrideValue = providers.gradleProperty("versionCodeOverride").orNull
val versionCodeOverride = versionCodeOverrideValue?.toIntOrNull()
    ?: versionCodeOverrideValue?.let {
        throw GradleException("versionCodeOverride must be a valid integer.")
    }
val versionNameOverride = providers.gradleProperty("versionNameOverride").orNull
val chaquopyBuildPythonOverride = providers.gradleProperty("chaquopyBuildPython").orNull

// ABIs nativas empacotadas. O APK publicado sai só com arm64-v8a: uns 50 MB dos 130 eram x86_64, que quase
// nenhum celular usa (só emulador e alguns Chromebooks). O Chaquopy 17 lê os ABIs só de defaultConfig.ndk e de productFlavors, não de
// buildTypes, então a escolha é feita pelas tarefas pedidas: qualquer tarefa "Publicada" leva só arm64-v8a;
// o build debug e os UI Tests mantêm os dois. Abreviação de tarefa (aP) não conta; o verificar-apk-nativo.py confere.
val abisEmpacotadas: Array<String> =
    if (gradle.startParameter.taskNames.any { it.contains("Publicada") }) {
        arrayOf("arm64-v8a")
    } else {
        arrayOf("arm64-v8a", "x86_64")
    }

android {
    namespace = "com.jonjonesbr.audiobookgen"
    compileSdk = 36

    lint {
        checkReleaseBuilds = false
    }

    signingConfigs {
        // Chave fixa do APK debug (fora do Git): mesma assinatura em toda versão, para o usuário
        // instalar a nova por cima da antiga. Sem o arquivo, o Gradle usa a chave debug padrão.
        if (hasDebugSigningProps) {
            create("debugFixa") {
                storeFile = File(debugSigningProps["storeFile"] as String)
                storePassword = debugSigningProps["storePassword"] as String
                keyAlias = debugSigningProps["keyAlias"] as String
                keyPassword = debugSigningProps["keyPassword"] as String
            }
        }
        if (hasValidSigningProps) {
            create("release") {
                storeFile = rootProject.file(keystoreProps["storeFile"] as String)
                storePassword = keystoreProps["storePassword"] as String
                keyAlias = keystoreProps["keyAlias"] as String
                keyPassword = keystoreProps["keyPassword"] as String
            }
        }
    }

    defaultConfig {
        applicationId = "com.jonjonesbr.audiobookgen"
        minSdk = 26
        targetSdk = 36
        versionCode = versionCodeOverride ?: 226
        versionName = versionNameOverride ?: "1.8.0"

        vectorDrawables {
            useSupportLibrary = true
        }

        // rb-46: testes de interface no emulador (app/src/androidTest), rodados pelo workflow ui-tests.yml.
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += abisEmpacotadas
        }

        externalNativeBuild {
            cmake {
                targets += listOf("pockettts_jni", "paradee_jni", "tinyvoca_jni", "kitten_jni", "moss_jni", "zonos_jni")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        debug {
            // O build de teste convive com o app publicado (que usa .debug, ver "publicada"): outro id, outros dados
            // e o nome "Lyly Teste" (src/debug/res), para testar no aparelho sem tocar na versão de uso diário.
            applicationIdSuffix = ".dev"
            if (hasDebugSigningProps) {
                signingConfig = signingConfigs.getByName("debugFixa")
            }
        }
        release {
            if (hasValidSigningProps) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        // APK publicado nas Releases do GitHub: build de produção (sem depuração, sem os atalhos exportados do
        // src/debug, com R8), mas com o MESMO id (.debug) e a MESMA chave fixa das versões anteriores, para instalar
        // por cima delas e manter os dados de quem já usa o app. O "release" acima fica para uma loja, com outro id.
        create("publicada") {
            initWith(buildTypes.getByName("release"))
            applicationIdSuffix = ".debug"
            // Nunca com a chave debug padrão: sem a chave fixa a variante fica sem assinatura e a tarefa para (ver abaixo).
            signingConfig = if (hasDebugSigningProps) signingConfigs.getByName("debugFixa") else null
            matchingFallbacks += listOf("release")
        }
    }

    buildFeatures {
        viewBinding = true
        aidl = true
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    packaging {
        resources {
            resources.excludes.add("/META-INF/{AL2.0,LGPL2.1}")
            resources.excludes.add("META-INF/kotlinx_coroutines_core.version")
            resources.pickFirsts.add("nonJvmMain/default/linkdata/package_androidx/0_androidx.knm")
            resources.pickFirsts.add("nonJvmMain/default/linkdata/root_package/0_.knm")
            resources.pickFirsts.add("nonJvmMain/default/linkdata/module")
            resources.pickFirsts.add("nativeMain/default/linkdata/root_package/0_.knm")
            resources.pickFirsts.add("nativeMain/default/linkdata/module")
            resources.pickFirsts.add("commonMain/default/linkdata/root_package/0_.knm")
            resources.pickFirsts.add("commonMain/default/linkdata/module")
            resources.pickFirsts.add("commonMain/default/linkdata/package_androidx/0_androidx.knm")
            resources.pickFirsts.add("META-INF/kotlin-project-structure-metadata.json")
            resources.merges.add("commonMain/default/manifest")
            resources.merges.add("nonJvmMain/default/manifest")
            resources.merges.add("nativeMain/default/manifest")
        }
    }

    testOptions {
        // rb-46: cada teste de interface roda no seu próprio processo de instrumentação (o orquestrador). Sem
        // clearPackageData: as capturas e o cache continuam no lugar depois de cada teste.
        execution = "ANDROIDX_TEST_ORCHESTRATOR"
        unitTests {
            // rb-1: o teste de fumaça do Leitor (Robolectric) infla layouts e lê recursos do app.
            isIncludeAndroidResources = true
            // Robolectric com o SDK 34 passa do heap padrão de 512 MB do worker de teste do Gradle.
            all {
                it.maxHeapSize = "1536m"
                // rb-5b: o log padrão do Gradle mostra só o tipo da exceção (ex.: AssertionError), sem a mensagem.
                // Sem relatório HTML publicado no Checks, este log é o único jeito de ver por que um teste falhou.
                it.testLogging {
                    events(org.gradle.api.tasks.testing.logging.TestLogEvent.FAILED)
                    exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                    showExceptions = true
                    showCauses = true
                    showStackTraces = true
                }
            }
        }
    }

}

// A variante publicada só sai assinada com a chave fixa. Sem ela, a tarefa para com mensagem clara, em vez de
// gerar um APK sem assinatura ou com outra chave (quem já tem o app não conseguiria atualizar).
// Só as tarefas que geram ou instalam o APK/AAB: as intermediárias (packagePublicadaResources,
// bundlePublicadaClassesToRuntimeJar, minifyPublicadaWithR8) ficam livres, para o Checks conferir o R8 da
// variante publicada sem segredos.
val TAREFAS_QUE_GERAM_PUBLICADA =
    Regex("(assemble|bundle|install|package)Publicada|packagePublicada(Bundle|UniversalApk)|signPublicadaBundle")
gradle.taskGraph.whenReady {
    val pediuPublicada = allTasks.any { tarefa ->
        tarefa.project.name == "app" && TAREFAS_QUE_GERAM_PUBLICADA.matches(tarefa.name)
    }
    if (pediuPublicada && !hasDebugSigningProps) {
        throw GradleException("A variante publicada exige a chave fixa (LYLY_DEBUG_SIGNING_PROPS). Sem ela, nada é gerado.")
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

chaquopy {
    defaultConfig {
        version = "3.11"
        chaquopyBuildPythonOverride?.let { buildPython(it) }
        // Pacotes Python puros com versão fixa: cada release embute exatamente o mesmo código, e uma mudança
        // do upstream (ex.: edge-tts, que segue um serviço não oficial) só entra quando a versão for trocada aqui.
        // aiohttp, Pillow e numpy têm partes nativas e vêm do repositório do Chaquopy, que só oferece algumas
        // versões por Python: ficam sem fixar para o Chaquopy escolher a compatível.
        pip {
            install("edge-tts==7.4.2")
            install("aiohttp")
            install("mutagen==1.48.1")
            install("Pillow")
            install("pypdf==6.21.2")
            install("python-docx==1.2.0")
            install("ebooklib==0.20")
            install("beautifulsoup4==4.15.0")
            install("httpx==0.28.1")
            install("numpy")                 // Requerido pelos motores ONNX locais
            install("olefile==0.47")         // Leitura do container OLE2 dos .doc (Word 97-2003)
            install("mobi==0.4.1")           // Desempacotamento de .mobi/.azw3 (Kindle) em EPUB/HTML
        }
    }
}

tasks.withType<JavaCompile> {
    options.compilerArgs.add("-Xlint:deprecation")
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.interpolator)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.startup.runtime)
    implementation(libs.material)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.localbroadcastmanager)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.viewpager2)
    implementation(libs.androidx.media)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.common)
    implementation(libs.androidx.media3.session)
    implementation(libs.androidx.security.crypto)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // Motor TTS neural local Kokoro-82M via Sherpa-ONNX (aprovação explícita do usuário,
    // 2026-09-02 — ver PLANO_MELHORIAS_V6). Variante static-link-onnxruntime: onnxruntime
    // embutido no libsherpa-onnx-jni.so (sem libonnxruntime.so avulso — sem conflito de soname
    // com o ORT 1.26 dedicado do Supertonic; ver LylyApplication). AAR oficial k2-fsa v1.13.7,
    // baixado do GitHub Releases (não existe no Maven Central). Os abiFilters (defaultConfig.ndk, ver
    // abisEmpacotadas no topo) já limitam o packaging.
    implementation(files("libs/sherpa-onnx-static-link-onnxruntime-1.13.7.aar"))

    // JNA (versão no catálogo) em formato aar: o Phonon TTS chama a libptts_ffi.so e o Pokka, a libpokka_ffi.so.
    // As .so não são versionadas: scripts/ci/build-phonon-ffi.sh e build-pokka-ffi.sh as compilam, e os workflows
    // as põem em jniLibs antes do Gradle.
    implementation("net.java.dev.jna:jna:${libs.versions.jna.get()}@aar")

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    // Versão alinhada com kotlinx-coroutines-android (implementation acima).
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockk)
    // rb-1: Robolectric para o teste de fumaça do Leitor (ui/ReaderActivitySmokeTest). Fixado em SDK 34 no teste.
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.work.testing) // mesma versão do work-runtime-ktx
    androidTestImplementation(libs.androidx.room.testing)
    // rb-46: testes de interface no emulador. Linha 1.6.x do androidx.test (a 1.7 não convive com o Kotlin 1.9.25).
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.espresso.core)
    androidTestImplementation(libs.androidx.test.uiautomator)
    androidTestUtil(libs.androidx.test.orchestrator)
    androidTestUtil(libs.androidx.test.services)
}

// Analise estatica (guardrail p/ a refatoracao incremental em andamento). O baseline registra
// os achados existentes na hora da introducao para nao travar o build por debito ja conhecido;
// so falha em issues NOVAS a partir daqui. Rodar `./gradlew :app:detektBaseline` para regenerar
// o baseline apos absorver debito de proposito (nunca pra "silenciar" issue nova).
// O detekt 1.23.8 foi compilado com Kotlin 2.0.21 e recusa rodar com outro compilador; o plugin do Kotlin 2.1
// do projeto puxaria a versão dele para a configuração do detekt.
configurations.matching { it.name == "detekt" }.configureEach {
    resolutionStrategy.eachDependency {
        if (requested.group == "org.jetbrains.kotlin") useVersion("2.0.21")
    }
}

detekt {
    buildUponDefaultConfig = true
    allRules = false
    baseline = file("$rootDir/detekt-baseline.xml")
}
