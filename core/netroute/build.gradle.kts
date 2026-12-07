plugins {
    alias(libs.plugins.chogumi.android.library)
    // 向 app 的 Koin 编译期校验导出 netRouteModule 的 DSL 定义提示
    alias(libs.plugins.chogumi.koin)
}

android {
    defaultConfig.consumerProguardFiles("consumer-rules.pro")
    // 测试夹具：feature 模块的 ViewModel 测试用它造一个不起核心、试连可控的 NetRoute（src/testFixtures）
    testFixtures {
        enable = true
    }
}

dependencies {
    // ObservedPreferences 与 outcomeOf；core:network（OkHttpCustomizer）随它传递
    implementation(projects.core.data)

    implementation(libs.ktor.client.okhttp)
    implementation(libs.androidx.datastore.preferences)
    // 代理线路下应用里的 WebView（回帖的人机验证页）经同一个代理：ProxyController
    implementation(libs.androidx.webkit)

    implementation(platform(libs.koin.bom))
    implementation(libs.koin.android)

    // 直连核心（Go 源码在 go/，tools/echcore/build.sh 生成，只含 arm64-v8a）：整个应用里只有本模块依赖它
    implementation(files("libs/echcore.aar"))

    testImplementation(testFixtures(projects.core.data))
    testFixturesApi(projects.core.model)
    testFixturesImplementation(projects.core.foundation)
    testFixturesImplementation(projects.core.network)
    testFixturesImplementation(libs.androidx.datastore.preferences)
    testFixturesImplementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit4)
    // 网页会话经核心的测试用生产工厂 createWebHttpClient（Ktor）
    testImplementation(libs.ktor.client.core)
    testImplementation(libs.kotlinx.coroutines.test)
    // 换线路时 h2 连接上在途的请求跑完：要一条真的 HTTP/2（h2c）连接
    testImplementation(libs.okhttp.mockwebserver3)
}
