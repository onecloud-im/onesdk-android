import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    `maven-publish`
    signing
}

val sdkGroup = providers.gradleProperty("GROUP").get()
val sdkArtifact = providers.gradleProperty("POM_ARTIFACT_ID").get()
val sdkVersion = providers.gradleProperty("VERSION_NAME").get()

group = sdkGroup
version = sdkVersion

android {
    namespace = "im.onecloud.onesdk"
    compileSdk = 36
    resourcePrefix = "onesdk_"

    defaultConfig {
        minSdk = 21
        consumerProguardFiles("consumer-rules.pro")
        buildConfigField("String", "SDK_VERSION", "\"$sdkVersion\"")
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            // 라이브러리는 줄이지 않는다 — 앱의 R8 이 consumer-rules.pro 와 함께 처리한다
            isMinifyEnabled = false
        }
    }

    compileOptions {
        // 오래된 앱 툴체인과도 맞도록 Java 8 바이트코드
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    testOptions {
        // 단위 시험은 JVM 에서 — android.jar 스텁이 예외 대신 기본값을 돌려준다
        unitTests.isReturnDefaultValues = true
    }

    publishing {
        singleVariant("release") {
            withSourcesJar()
        }
    }
}

kotlin {
    explicitApi()
    // 오래된 Kotlin(1.9 · React Native 앱 등)으로 빌드하는 앱도 읽을 수 있게 메타데이터 · 표준 라이브러리를 1.9 로 맞춘다
    // (Kotlin 컴파일러는 한 단계 위 버전의 메타데이터까지 읽으므로 1.8 앱도 된다)
    coreLibrariesVersion = "1.9.24"
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_1_8)
        apiVersion.set(KotlinVersion.KOTLIN_1_9)
        languageVersion.set(KotlinVersion.KOTLIN_1_9)
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.process)
    // FCM — 앱이 google-services 플러그인(또는 FirebaseApp 수동 초기화)으로 Firebase 를 설정해야 한다
    implementation(libs.firebase.messaging)
    // 채팅의 WebSocket · HTTP
    implementation(libs.okhttp)

    testImplementation(libs.junit)
    // 단위 시험에서 진짜 org.json 을 쓴다(android.jar 의 org.json 은 스텁)
    testImplementation(libs.org.json)
}

// 빈 javadoc jar — Maven Central 규칙(소스 · javadoc jar 필수)을 맞추기 위한 자리
val emptyJavadocJar by tasks.registering(Jar::class) {
    archiveClassifier.set("javadoc")
    from(layout.projectDirectory.file("../README.md"))
}

afterEvaluate {
    publishing {
        repositories {
            // Maven Central 에 올릴 묶음의 재료. sdks/onesdk/release/maven-central.sh 가 모아서 zip 으로 만든다
            maven {
                name = "central"
                url = uri(rootProject.layout.buildDirectory.dir("central"))
            }
        }
        publications {
            register<MavenPublication>("release") {
                groupId = sdkGroup
                artifactId = sdkArtifact
                version = sdkVersion
                from(components["release"])
                artifact(emptyJavadocJar)

                pom {
                    name.set("OneSDK for Android")
                    description.set("클라우드챗 채팅 · 활동 피드, 앱 푸시(FCM), 인앱 메시지, 이벤트 수집 Android SDK")
                    url.set("https://www.onecloud.im")
                    licenses {
                        license {
                            name.set("MIT License")
                            url.set("https://opensource.org/licenses/MIT")
                        }
                    }
                    developers {
                        developer {
                            id.set("onecloud")
                            name.set("OneCloud")
                        }
                    }
                    scm {
                        url.set("https://github.com/onecloud-im/onesdk-android")
                        connection.set("scm:git:https://github.com/onecloud-im/onesdk-android.git")
                    }
                }
            }
        }
    }
}

// 서명 열쇠가 있을 때만 서명한다. 열쇠는 환경 변수로만 받고 저장소에 두지 않는다
val signingKey = providers.environmentVariable("ONESDK_SIGNING_KEY")
if (signingKey.isPresent) {
    signing {
        useInMemoryPgpKeys(signingKey.get(), providers.environmentVariable("ONESDK_SIGNING_PASSWORD").getOrElse(""))
        sign(publishing.publications)
    }
}
