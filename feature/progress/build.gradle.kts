plugins {
    alias(libs.plugins.chogumi.android.feature)
    alias(libs.plugins.chogumi.android.robolectric)
}

dependencies {
    // 页面面板只能画在导航项里：面板测试用 core:ui 测试夹具的宿主
    testImplementation(testFixtures(projects.core.ui))
}
