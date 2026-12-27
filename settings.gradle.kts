pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "apk_analy"

// Every directory under apps/ that contains a build.gradle.kts is an independent
// LSPosed module module (project path: :apps:<directory-name>).
val appsDir = file("apps")
if (appsDir.isDirectory) {
    appsDir.listFiles()
        ?.filter { it.isDirectory && File(it, "build.gradle.kts").isFile }
        ?.sortedBy { it.name }
        ?.forEach { appDir ->
            include(":apps:${appDir.name}")
            project(":apps:${appDir.name}").projectDir = appDir
        }
}
