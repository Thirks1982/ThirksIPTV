plugins { id("com.android.application") }
android {
 namespace = "com.thirks.iptv.shortcut"
 compileSdk = 34
 defaultConfig { applicationId = "com.thirks.iptv.shortcut"; minSdk = 23; targetSdk = 28; versionCode = 1; versionName = "1.0" }
 sourceSets.getByName("main").res.srcDir(layout.buildDirectory.dir("shortcutRes"))
}
val copyShortcutArtwork by tasks.registering(Copy::class) {
 from("../app/src/main/res") {
  include("mipmap-*/tv_launcher.png", "drawable-*/banner.png")
 }
 into(layout.buildDirectory.dir("shortcutRes"))
}
tasks.named("preBuild") { dependsOn(copyShortcutArtwork) }
