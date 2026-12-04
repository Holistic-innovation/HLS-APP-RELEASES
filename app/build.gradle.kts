plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
 namespace = "com.holistic.staff.pilot"
 compileSdk = 35
 defaultConfig { applicationId = "com.holistic.staff.pilot"; minSdk = 23; targetSdk = 35; versionCode = 4; versionName = "0.3.1-pilot" }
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