pluginManagement {
    repositories {
        // 国内镜像优先：中国大陆直连 google()/mavenCentral() 经常超时。
        // ⚠️ 但 mavenCentral() 必须排在阿里云前面：阿里云 gradle-plugin 仓库对
        // KSP 的 plugin marker（com.google.devtools.ksp.gradle.plugin）会返回 502，
        // 导致 "Plugin [id: 'com.google.devtools.ksp'] was not found"。
        // 官方源直连在本机实测可用（2~3 MB/s），所以放前面不影响速度。
        mavenCentral()
        gradlePluginPortal()

        maven("https://maven.aliyun.com/repository/gradle-plugin")
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/central")
        maven("https://maven.aliyun.com/repository/public")

        // 官方源兜底
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/central")
        maven("https://maven.aliyun.com/repository/public")
        google()
        mavenCentral()
    }
}

rootProject.name = "HUELPocket"
include(":app")
include(":glass-ui")
