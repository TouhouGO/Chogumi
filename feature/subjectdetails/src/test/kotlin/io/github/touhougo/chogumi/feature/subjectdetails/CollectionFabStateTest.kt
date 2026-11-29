package io.github.touhougo.chogumi.feature.subjectdetails

import io.github.touhougo.chogumi.core.foundation.Failure
import io.github.touhougo.chogumi.core.foundation.Load
import io.github.touhougo.chogumi.core.model.CollectionType
import io.github.touhougo.chogumi.core.model.SubjectBo
import io.github.touhougo.chogumi.core.model.SubjectType
import io.github.touhougo.chogumi.core.model.UserCollectionBo
import io.github.touhougo.chogumi.core.ui.collection.CollectionSheetState
import io.github.touhougo.chogumi.core.ui.collection.CollectionSheetWrite
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * FAB 四态投影的守卫测试。
 *
 * [CollectionFabState] 不是新真源：它由面板改的本页作品（[SubjectDetailsUiState.collectionWork]）、收藏区块（[SubjectDetailsUiState.collection]）与面板写入在途标记投影而来。
 * 这里钉住四件事：
 * 1. 作品已到时收藏的三拍各对应一态：等待 → LOADING（FAB 可见、不开面板），就绪（含 404 确认没收藏）→ READY，取不到 → SETTLED_NO_DATA；
 * 2. 收藏虽已就绪但作品本体尚未到达（`collectionWork == null`）时仍为 LOADING，不提前进入 READY 打开空壳面板；
 * 3. SAVING 优先：保存或移除请求在途时不管收藏处于哪一拍都是 SAVING；
 * 4. 在途标记归位后立刻回到收藏与作品决定的那一态。
 */
class CollectionFabStateTest {

    private val subject = SubjectBo(id = 8, type = SubjectType.ANIME, name = "作品", nameCn = "作品")
    private val doing = UserCollectionBo(subjectId = 8, subjectType = SubjectType.ANIME, type = CollectionType.DOING)

    private val loads: List<Load<UserCollectionBo?>> = listOf(
        Load.Pending,
        Load.Ready(doing),
        Load.Ready(null),
        Load.Failed(Failure.Offline),
    )

    @Test
    fun `收藏的每一拍各对应一态`() {
        val loadedSubject = Load.Ready(subject)
        assertEquals(CollectionFabState.LOADING, SubjectDetailsUiState(subjectLoad = loadedSubject, collection = Load.Pending).fabState)
        assertEquals(CollectionFabState.READY, SubjectDetailsUiState(subjectLoad = loadedSubject, collection = Load.Ready(doing)).fabState)
        assertEquals(CollectionFabState.READY, SubjectDetailsUiState(subjectLoad = loadedSubject, collection = Load.Ready(null)).fabState, "404 确认没收藏：以新建打开")
        assertEquals(CollectionFabState.SETTLED_NO_DATA, SubjectDetailsUiState(subjectLoad = loadedSubject, collection = Load.Failed(Failure.Offline)).fabState)
    }

    @Test
    fun `收藏已就绪但作品本体尚未到达时仍为LOADING不开面板`() {
        assertEquals(CollectionFabState.LOADING, SubjectDetailsUiState(subjectLoad = Load.Pending, collection = Load.Ready(doing)).fabState)
        assertEquals(CollectionFabState.LOADING, SubjectDetailsUiState(subjectLoad = Load.Pending, collection = Load.Ready(null)).fabState)
    }

    @Test
    fun `写入在途时一律为SAVING 归位后回到收藏决定的态`() {
        loads.forEach { load ->
            val idle = SubjectDetailsUiState(subjectLoad = Load.Ready(subject), collection = load)
            CollectionSheetWrite.entries.forEach { writing ->
                val busy = idle.copy(collectionSheet = CollectionSheetState(writing = writing))
                assertEquals(CollectionFabState.SAVING, busy.fabState, "收藏为 $load 时 $writing 在途必须投影为 SAVING")
                assertEquals(idle.fabState, busy.copy(collectionSheet = CollectionSheetState()).fabState, "在途标记归位后不得滞留 SAVING")
            }
        }
    }
}
