plugins {
    id("ext-android")
}

extension {
    name = "CloudStream"
    className = ".CloudStreamFactory"
    versionCode = 1

    source {
        lang = "all"
    }
}

dependencies {
    //noinspection UseTomlInstead
    implementation("com.github.recloudstream.cloudstream:library:v4.8.0") {

        // exclude dependencies guaranteed by source-api https://github.com/komikku-app/anikku/blob/main/source-api/build.gradle.kts
        exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-serialization-json")
        exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-serialization-json-jvm")
        exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-serialization-core")
        exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-serialization-core-jvm")
        exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-coroutines-core")
        exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-coroutines-core-jvm")
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-reflect")
        exclude(group = "org.jetbrains.kotlin", module = "kotlin-stdlib")

        exclude(group = "org.jsoup", module = "jsoup")

        exclude(group = "com.squareup.okhttp3")      // okhttp, logging, brotli, dnsoverhttps
        exclude(group = "com.squareup.okio")         // okio, okio-jvm

        // Likely provided by Anikku and forks
        exclude(group = "androidx.annotation", module = "annotation")
    }

    //noinspection UseTomlInstead
    compileOnly("androidx.preference:preference-ktx:1.2.1")

    // ============================= CloudStream library dependencies =============================
    // https://github.com/recloudstream/cloudstream/blob/master/library/build.gradle.kts#L35-L43

    //noinspection UseTomlInstead
    compileOnly("com.github.Blatzar:NiceHttp:0.4.13")

    // NOTE from CloudStream: Keep Jackson pinned, newer versions break old Androids
    //noinspection NewerVersionAvailable,UseTomlInstead
    compileOnly("com.fasterxml.jackson.module:jackson-module-kotlin:2.13.1")

    //noinspection UseTomlInstead
    compileOnly("org.mozilla:rhino:1.8.0")
//
//    //noinspection UseTomlInstead
//    implementation("com.github.teamnewpipe:NewPipeExtractor:v0.24.6")
//
//    //noinspection UseTomlInstead
//    implementation("com.uwetrottmann.tmdb2:tmdb-java:2.13.0")
//
//    //noinspection UseTomlInstead
//    implementation("me.xdrop:fuzzywuzzy:1.4.0")

    // ============================= CloudStream plugins dependencies =============================
    //noinspection UseTomlInstead
//    implementation("androidx.appcompat:appcompat:1.7.1")
}

//android {
////    compileSdkVersion 34 // to support androidx.appcompat:appcompat:1.7.1
//    kotlinOptions {
//        freeCompilerArgs += "-Xmulti-platform"
//    }
//}