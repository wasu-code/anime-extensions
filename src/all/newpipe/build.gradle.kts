import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService

plugins {
    id("ext-android")
}

buildscript {
    repositories {
        mavenCentral()
        maven("https://jitpack.io")
    }

    dependencies {
        //noinspection UseTomlInstead
        classpath("com.github.teamnewpipe:NewPipeExtractor:v0.27.1")
    }
}

extension {
    name = "NewPipe"
    className = ".NewPipeFactory"
    versionCode = 1

    val blacklist: List<StreamingService> = listOf(
        ServiceList.Bandcamp,
        ServiceList.SoundCloud,
    )

    ServiceList.all()
        .filterNot { it in blacklist }
        .forEach { service ->
            source {
                lang = "all"
                name = service.serviceInfo.name
                baseUrl = service.baseUrl
            }
        }
}

/** Remeber to update in buildscript block as well */
val extractorsLibVersion = "v0.27.1"

dependencies {
    //noinspection UseTomlInstead
    implementation("com.github.teamnewpipe:NewPipeExtractor:$extractorsLibVersion")
    implementation(project(":lib:anikku-api"))
}

android {
    defaultConfig {
        buildConfigField(
            "String",
            "LIB_VERSION",
            "\"$extractorsLibVersion\""
        )
    }
}