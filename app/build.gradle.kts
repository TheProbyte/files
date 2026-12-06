plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val buildNumber = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()

// Google Drive's sign-in client (an iOS-type OAuth client from the person's own Google Cloud project; not a secret,
// it's in every copy of the app). It comes from the repo's Actions variable DRIVE_CLIENT_ID; without it, Drive says
// it isn't set up. Anything that isn't shaped like a client ID is ignored.
val driveClient = (System.getenv("DRIVE_CLIENT_ID") ?: "").trim()
    .takeIf { Regex("[0-9]+-[a-z0-9]+\\.apps\\.googleusercontent\\.com").matches(it) } ?: ""

android {
    namespace = "com.theprobyte.files"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.theprobyte.files"
        minSdk = 33
        targetSdk = 35
        versionCode = buildNumber
        versionName = "0.1.$buildNumber"
        manifestPlaceholders["driveClient"] = driveClient
        // Google sends the sign-in back to the client's own reversed name.
        manifestPlaceholders["driveScheme"] = if (driveClient.isEmpty()) "com.theprobyte.files.nodrive"
            else "com.googleusercontent.apps." + driveClient.removeSuffix(".apps.googleusercontent.com")
    }

    // Gradle never sees the signing key: CI builds this unsigned, then signs it in a separate job
    // with the key from repo secrets (see .github/workflows/build.yml).

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
}

dependencies {
    // Nothing but Android itself. Plain JVM tests only: Android's own org.json is a stub off the phone.
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
