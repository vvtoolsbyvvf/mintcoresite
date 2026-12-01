plugins {
    java
}

group = "pl.mintcore.logincore"
version = "261123-1524-SNAPSHOT"

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.extendedclip.com/content/repositories/placeholderapi/")
    maven("https://repo.dmulloy2.net/repository/public/")
    maven("https://maven.enginehub.org/repo/")
    maven("https://jitpack.io")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:1.21.11-R0.1-SNAPSHOT")
    compileOnly("me.clip:placeholderapi:2.11.6")
    compileOnly("com.comphenix.protocol:ProtocolLib:5.4.0-SNAPSHOT") {
        isTransitive = false
    }
    compileOnly("com.sk89q.worldedit:worldedit-bukkit:7.3.8") {
        isTransitive = false
    }
    compileOnly("com.sk89q.worldedit:worldedit-core:7.3.8") {
        isTransitive = false
    }
    compileOnly("com.sk89q.worldguard:worldguard-bukkit:7.0.13") {
        isTransitive = false
    }
    compileOnly("com.sk89q.worldguard:worldguard-core:7.0.13") {
        isTransitive = false
    }
    compileOnly("net.luckperms:api:5.4") {
        isTransitive = false
    }
    compileOnly("com.github.MilkBowl:VaultAPI:1.7") {
        isTransitive = false
    }
    compileOnly("com.github.spotbugs:spotbugs-annotations:4.10.3")
}

tasks.processResources {
    from("website") {
        into("web")
        exclude(
            "bridge.php",
            "bridge-config.php",
            "router.php",
            "storage/**",
            "INFINITYFREE_SETUP.txt",
            "RAILWAY_SETUP.txt"
        )
    }
}

tasks.jar {
    archiveFileName.set("MintCore-0.2.jar")
}
