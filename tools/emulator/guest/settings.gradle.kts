// Somebody else's app, for tools/emulator/guest.py: a page with fields, a picture to copy, and a
// password manager with made-up logins. A project of its own, so nothing of it can end up in Crescent.
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "guest"
