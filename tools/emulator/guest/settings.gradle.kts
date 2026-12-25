// Somebody else's app, for tools/emulator/guest.py: a page with fields, a picture to copy, a password
// manager with made-up logins, and exploring by touch as TalkBack has it. A project of its own, so
// nothing of it can end up in Crescent.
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
