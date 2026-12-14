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
        // 国内镜像只在本地用：本地构建时 dl.google.com 常连不上。
        // CI 的 runner 在海外，直连 google/mavenCentral 更快，而且阿里云
        // 偶尔对个别 POM 返回 502 —— Gradle 把 5xx 当仓库故障，会整个禁用
        // 该仓库，连累后面一串依赖（v2.4.0 的 release 就栽在
        // commons-parent-69 这个 POM 的 502 上），所以 CI 不走镜像。
        if (System.getenv("CI") == null) {
            maven { url = uri("https://maven.aliyun.com/repository/google") }
            maven { url = uri("https://maven.aliyun.com/repository/public") }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "Life798Mini"
include(":app")
