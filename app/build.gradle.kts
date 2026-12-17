plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose") }
android {
  namespace = "vn.formsmart"; compileSdk = 35
  defaultConfig { applicationId = "vn.formsmart"; minSdk = 26; targetSdk = 35; versionCode = 1; versionName = "1.0" }
  signingConfigs { getByName("debug") { storeFile = rootProject.file("debug.p12"); storeType = "pkcs12"; storePassword = "android"; keyAlias = "androiddebugkey"; keyPassword = "android" } }
  buildFeatures { compose = true }
  compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
  kotlinOptions { jvmTarget = "17" }
}
dependencies {
  implementation(platform("androidx.compose:compose-bom:2024.12.01"))
  implementation("androidx.compose.material3:material3")
  implementation("androidx.activity:activity-compose:1.9.3")
  implementation("com.google.android.gms:play-services-auth:21.3.0")
}
