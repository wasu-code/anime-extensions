plugins {
    id("ext-android")
}

extension {
    name = "AnyWeb"
    className = ".AnyWeb"
    versionCode = 1

    source {
        lang = "all"
    }
}

dependencies {
    implementation(project(":lib:playlist-utils"))
}
