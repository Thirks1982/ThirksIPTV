plugins { id("com.android.application") }
android {
 namespace = "com.thirks.iptv.shortcut"
 compileSdk = 34
 defaultConfig { applicationId = "com.thirks.iptv.shortcut"; minSdk = 23; targetSdk = 28; versionCode = 1; versionName = "1.0" }
 sourceSets.getByName("main").res.srcDir("../app/src/main/res")
}
