// The Launcher: records the baseline profile on an emulator (GitHub Actions, see
// .github/workflows/baseline-profile.yml). Never run on the laptop.
plugins {
	alias(libs.plugins.android.test)
	alias(libs.plugins.androidx.baselineprofile)
}

kotlin {
	jvmToolchain(libs.versions.java.jdk.get().toInt())
}

android {
	namespace = "app.thelauncher.baselineprofile"
	compileSdk = libs.versions.android.compileSdk.get().toInt()

	defaultConfig {
		minSdk = 28
		targetSdk = libs.versions.android.targetSdk.get().toInt()
		testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
	}

	targetProjectPath = ":app"
}

baselineProfile {
	useConnectedDevices = true
}

dependencies {
	implementation(libs.androidx.test.junit)
	implementation(libs.androidx.uiautomator)
	implementation(libs.androidx.benchmark.macro)
}
