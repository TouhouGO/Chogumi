package io.github.touhougo.chogumi.core.data.repository

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey

/**
 * chogumi_preferences DataStore 里各偏好键的**单一真源**。
 *
 * 集中声明避免键名在多处漂移。读写方：[PreferencesRepository]、按账号的同步时刻（`DataStoreSyncPreferenceStore`）、
 * 置顶小组（`GroupRepository`）、NSFW 偏好缓存（`NsfwPreferenceRepository`）、绝交名单缓存（`BlocklistRepository`）、好友名单缓存（`FriendsRepository`）。
 */
object PreferenceKeys {
    val THEME_MODE = stringPreferencesKey("pref_theme_mode")
    val COLOR_MODE = stringPreferencesKey("pref_color_mode")
    val COLOR_SEED = longPreferencesKey("pref_color_seed")

    /** 选中的配色方案：见 `ThemePreset`，只在配色来源是方案时起作用。 */
    val COLOR_PRESET = stringPreferencesKey("pref_color_preset")

    /** 体验模式（完整 / 专注）：见 `ExperienceMode`，缺省即完整模式。 */
    val EXPERIENCE_MODE = stringPreferencesKey("pref_experience_mode")

    /** 是否显示公共评分（[PreferencesRepository.showPublicRatings]）：默认 true。与 [EXPERIENCE_MODE] 正交。 */
    val SHOW_PUBLIC_RATINGS = booleanPreferencesKey("pref_show_public_ratings")

    /** 封面上是否画分数角标（[PreferencesRepository.showCoverScores]）：默认 true；只在 [SHOW_PUBLIC_RATINGS] 开着时起作用。 */
    val SHOW_COVER_SCORES = booleanPreferencesKey("pref_show_cover_scores")

    /** 个人主页收藏与进度页按个人评分排序时，封面上是否画我的评分角标（[PreferencesRepository.showPersonalCoverScores]）：默认 true；与 [SHOW_PUBLIC_RATINGS]、[EXPERIENCE_MODE] 独立。 */
    val SHOW_PERSONAL_COVER_SCORES = booleanPreferencesKey("pref_show_personal_cover_scores")

    /** 名字旁画不画「好友」小牌（[PreferencesRepository.showFriendMarks]）：默认 true；专注模式下不起作用。 */
    val SHOW_FRIEND_MARKS = booleanPreferencesKey("pref_show_friend_marks")
    val SHOW_DOLLARS = booleanPreferencesKey("pref_show_dollars")

    /** 评论排序偏好（`CommentSortPreference` 的名字）；读盘经 `PreferencesRepository` 的 `enumOr` 收敛。 */
    val COMMENT_SORT_PREFERENCE = stringPreferencesKey("pref_comment_sort_preference")

    /** 用户在评论区上次手动切换的排序（`TopicSort` 的名字）；供「记忆上次」档位在下次进评论区时使用。 */
    val COMMENT_SORT_REMEMBERED = stringPreferencesKey("pref_comment_sort_remembered")

    /**
     * 首页「待看」显示条数。可选值与默认值的真源是 `ToWatchLimit`，
     * [PreferencesRepository.toWatchLimit] 读盘时会 coerce（不在 [ToWatchLimit.OPTIONS] 里 → 默认）。
     */
    val HOME_TO_WATCH_LIMIT = intPreferencesKey("pref_home_to_watch_limit")

    /** 阅读字号档位（`ReadingTextSize` 的名字）；读盘经 `PreferencesRepository` 的 `enumOr` 收敛。 */
    val READING_TEXT_SIZE = stringPreferencesKey("pref_reading_text_size")

    /** 进度页启动时打开的分类（`SubjectType` 的名字；没有这个键 = 全部）。读盘经 [PreferencesRepository.progressDefaultType] 收敛。 */
    val PROGRESS_DEFAULT_TYPE = stringPreferencesKey("pref_progress_default_type")

    /** 探索页点顶部搜索框时默认进入「全部」分类（[PreferencesRepository.exploreSearchAll]）：没有这个键 = 关着（按当前分类进入）。 */
    val EXPLORE_SEARCH_ALL = booleanPreferencesKey("pref_explore_search_all")

    /** 仅在用户主动开启后记录探索页预设与自建作品模块的浏览位置。 */
    val EXPLORE_RESUME = booleanPreferencesKey("pref_explore_resume")

    /** 封面画质档位（`CoverQuality` 的名字）；读盘经 `PreferencesRepository` 的 `enumOr` 收敛。 */
    val COVER_QUALITY = stringPreferencesKey("pref_cover_quality")

    /** 简单返回动画（[PreferencesRepository.simpleBack]）：返回不演缩小预览，走整页滑走的普通返回。没有这个键 = 关着。 */
    val SIMPLE_BACK = booleanPreferencesKey("pref_simple_back")

    /** 刷新率（整数 Hz，`RefreshRate.SYSTEM` = 跟随系统）；存原值，这块屏有没有这一档由 `RefreshRate.effective` 判。 */
    val REFRESH_RATE = intPreferencesKey("pref_refresh_rate")

    /** 手势引导放过了（[PreferencesRepository.gestureTourShown]）：没有这个键 = 还没放过。 */
    val GESTURE_TOUR_SHOWN = booleanPreferencesKey("pref_gesture_tour_shown")

    /** 自动检查更新开没开（[PreferencesRepository.updateCheck]）：没有这个键 = 开着。 */
    val UPDATE_CHECK = booleanPreferencesKey("pref_update_check")

    /** 自动检查更新的间隔（`UpdateCheckInterval` 的名字）；读盘经 `PreferencesRepository` 的 `enumOr` 收敛。 */
    val UPDATE_CHECK_INTERVAL = stringPreferencesKey("pref_update_check_interval")

    /** 检查更新时也看预发布版（[PreferencesRepository.updatePrerelease]）：没有这个键 = 只看正式版。 */
    val UPDATE_PRERELEASE = booleanPreferencesKey("pref_update_prerelease")

    /** 上次查到最新版的时刻（epoch 毫秒）：检查间隔从它起算；没查到过就没有这个键。 */
    val UPDATE_CHECKED_AT = longPreferencesKey("pref_update_checked_at")

    /** 用户在更新提示里「忽略」的那一版的 versionCode：它和更早的版本不再提示。 */
    val UPDATE_IGNORED_VERSION_CODE = intPreferencesKey("pref_update_ignored_version_code")

    /** 社区提醒发不发系统通知（[PreferencesRepository.notificationSettings]）：没有这个键 = 关。 */
    val NOTIFY_COMMUNITY = booleanPreferencesKey("pref_notify_community")

    /** 社区提醒多久查一次（`CommunityCheckInterval` 的名字）；读盘经 `enumOr` 收敛。 */
    val NOTIFY_COMMUNITY_INTERVAL = stringPreferencesKey("pref_notify_community_interval")

    /** 放送提醒发不发系统通知：没有这个键 = 关。 */
    val NOTIFY_AIRING = booleanPreferencesKey("pref_notify_airing")

    /** 放送提醒怎么发（`AiringReminderMode` 的名字）；读盘经 `enumOr` 收敛。 */
    val NOTIFY_AIRING_MODE = stringPreferencesKey("pref_notify_airing_mode")

    /** 每天定时汇总的时刻（从 0 点起的分钟数）；不在 0..1439 里读成默认。 */
    val NOTIFY_AIRING_DAILY_MINUTE = intPreferencesKey("pref_notify_airing_daily_minute")

    /** 第一次打开提醒时问过「后台运行」了（[PreferencesRepository.backgroundPrompted]）：只问这一次。 */
    val NOTIFY_BACKGROUND_PROMPTED = booleanPreferencesKey("pref_notify_background_prompted")

    /**
     * 系统通知的记账（`SystemNoticeLedger`），按账号：社区提醒的基线（发过与跳过的最大提醒 id）、上一轮记下的未读短信条数。
     * 实际键为 `notify_ledger_baseline_<accountId>` 等；关掉社区提醒、换了账号时整组清掉。
     */
    const val NOTICE_LEDGER_PREFIX = "notify_ledger_"

    fun noticeBaselineKey(accountId: Int) = intPreferencesKey("${NOTICE_LEDGER_PREFIX}baseline_$accountId")
    /** 没有交给系统的提醒id，按账号保留，下一轮重试。 */
    fun deferredNoticesKey(accountId: Int) = androidx.datastore.preferences.core.stringSetPreferencesKey("${NOTICE_LEDGER_PREFIX}deferred_$accountId")

    fun notifiedMessagesKey(accountId: Int) = intPreferencesKey("${NOTICE_LEDGER_PREFIX}messages_$accountId")

    /** 今天已经发过的放送提醒（`SystemNoticeLedger`）：`<accountId>|<放送日>|<作品 id,…>`，汇总记成作品 id 0；换了一天或账号就从头记。 */
    val AIRING_POSTED = stringPreferencesKey("notify_airing_posted")

    /** 最近搜索整表的会话归属；SearchRepository 删除旧行成功后才允许新归属读取。 */
    val RECENT_SEARCH_OWNER = stringPreferencesKey("recent_search_owner")

    /** 收藏全量同步「上次成功时刻」（epoch 毫秒）的键前缀；实际键为 `pref_collection_synced_at_<accountId>`。 */
    private const val COLLECTION_SYNCED_AT_PREFIX = "pref_collection_synced_at_"

    fun collectionSyncedAtKey(accountId: Int) = longPreferencesKey("$COLLECTION_SYNCED_AT_PREFIX$accountId")

    /** 置顶的小组（`GroupRepository.pinned`）的键前缀；实际键为 `pref_pinned_groups_<accountId>`，按账号分开。 */
    private const val PINNED_GROUPS_PREFIX = "pref_pinned_groups_"

    fun pinnedGroupsKey(accountId: Int) = stringPreferencesKey("$PINNED_GROUPS_PREFIX$accountId")

    /**
     * 服务端 NSFW 偏好的按账号缓存（`NsfwPreferenceRepository`）：服务端算出的 `allowNsfw`、账号的 `show_nsfw_subject`
     * 开关、现在能不能改它。实际键为 `nsfw_allow_<accountId>` 等。
     */
    fun nsfwAllowKey(accountId: Int) = booleanPreferencesKey("nsfw_allow_$accountId")
    fun nsfwShowKey(accountId: Int) = booleanPreferencesKey("nsfw_show_$accountId")
    fun nsfwCanSetKey(accountId: Int) = booleanPreferencesKey("nsfw_canset_$accountId")

    /** 绝交名单的按账号缓存（`BlocklistRepository`）：用户 id 以逗号连起来，与读到它的时刻（epoch 毫秒）。 */
    fun blocklistKey(accountId: Int) = stringPreferencesKey("blocklist_$accountId")
    fun blocklistFetchedAtKey(accountId: Int) = longPreferencesKey("blocklist_at_$accountId")

    /** 自己关注的人的按账号缓存（`FriendsRepository`）：用户 id 以逗号连起来，与读到它的时刻（epoch 毫秒）。 */
    fun friendsKey(accountId: Int) = stringPreferencesKey("friends_$accountId")
    fun friendsFetchedAtKey(accountId: Int) = longPreferencesKey("friends_at_$accountId")
}
