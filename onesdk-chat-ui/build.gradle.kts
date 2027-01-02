import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    `maven-publish`
    signing
}

val sdkGroup = providers.gradleProperty("GROUP").get()
val sdkArtifact = providers.gradleProperty("POM_ARTIFACT_ID").get() + "-chat-ui"
val sdkVersion = providers.gradleProperty("VERSION_NAME").get()

group = sdkGroup
version = sdkVersion

android {
    namespace = "im.onecloud.onesdk.chat.ui"
    compileSdk = 36
    resourcePrefix = "onesdk_"

    defaultConfig {
        minSdk = 21
    }

    buildFeatures {
        compose = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        // Compose 라이브러리의 인라인 함수가 11 이라 더 낮출 수 없다
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    testOptions {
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
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_11)
        // Compose 컴파일러는 2.0 부터다. 앱의 Kotlin 이 조금 오래되어도 읽을 수 있게 낮춘다
        apiVersion.set(KotlinVersion.KOTLIN_2_0)
        languageVersion.set(KotlinVersion.KOTLIN_2_0)
    }
}

dependencies {
    api(project(":onesdk"))
    api(platform(libs.androidx.compose.bom))
    api(libs.androidx.compose.foundation)
    implementation(libs.androidx.compose.material3)
    // 뒤로 가기 · 파일 고르기
    implementation(libs.androidx.activity.compose)

    testImplementation(libs.junit)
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
                    name.set("OneSDK Chat UI for Android")
                    description.set("OneCloud 채팅 · 활동 피드 화면 키트 (Jetpack Compose)")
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
