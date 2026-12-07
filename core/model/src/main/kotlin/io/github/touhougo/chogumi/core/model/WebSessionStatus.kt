package io.github.touhougo.chogumi.core.model

/**
 * 本机网页会话（Cookie）的只读就绪状态。
 *
 * 仅反映本机存储与 Keystore 密钥是否可用，不向站点发起网络验证，也不清理既有密文。
 */
enum class WebSessionStatus {
    /** 已保存密文且本机 Keystore 可正常解开。 */
    READY,

    /** 本机未保存网页会话（游客、浏览器授权或手动令牌登录）。 */
    ABSENT,

    /** 本机存有密文但 Keystore 无法解开（如锁屏凭据变更后密钥失效）。 */
    UNREADABLE,
}
