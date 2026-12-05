plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
 namespace = "com.holistic.staff.pilot"
 compileSdk = 35
 defaultConfig { applicationId = "com.holistic.staff.pilot"; minSdk = 26; targetSdk = 29; versionCode = 6; versionName = "0.5.0-pilot" }
 buildTypes { getByName("debug") { isDebuggable = false } }
 // Keep the deployed WebView host's target behaviour for these directly distributed APKs.
 lint { disable += "ExpiredTargetSdkVersion" }
 flavorDimensions += "host"
 productFlavors {
  create("teacher") { dimension="host"; applicationId="com.holisticacademy.teacherlb"; versionCode=177; versionName="1.7.7"; manifestPlaceholders["hostClass"]="hls.classroom.ViewActivity"; manifestPlaceholders["roleLabel"]="HLS Teacher" }
  create("administrator") { dimension="host"; applicationId="com.holisticacademy.adminap11"; versionCode=138; versionName="1.3.8"; manifestPlaceholders["hostClass"]="hls.classroom.HardActivity"; manifestPlaceholders["roleLabel"]="HLS Administrator" }
  create("principal") { dimension="host"; applicationId="com.holisticacademy.principal.live"; versionCode=120; versionName="1.1.10"; manifestPlaceholders["hostClass"]="hls.classroom.SaveActivity"; manifestPlaceholders["roleLabel"]="HLS Principal" }
 }
 compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
 kotlinOptions { jvmTarget = "17" }
}
dependencies {
 implementation("androidx.core:core-ktx:1.15.0")
 implementation("androidx.fragment:fragment-ktx:1.8.5")
 implementation("androidx.biometric:biometric:1.1.0")
 implementation("com.google.android.gms:play-services-location:21.3.0")
 implementation("com.journeyapps:zxing-android-embedded:4.3.0")
}