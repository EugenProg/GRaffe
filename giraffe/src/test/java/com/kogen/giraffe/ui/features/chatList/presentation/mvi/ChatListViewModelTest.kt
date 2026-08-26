package com.kogen.giraffe.ui.features.chatList.presentation.mvi

import com.google.common.truth.Truth.assertThat
import com.kogen.giraffe.ui.common.domain.models.GiraffeChat
import com.kogen.giraffe.ui.common.domain.models.GiraffeChatStatus
import com.kogen.giraffe.ui.common.domain.models.GiraffeLogEntry
import com.kogen.giraffe.ui.common.domain.models.GiraffeRestCall
import com.kogen.giraffe.ui.features.chatList.domain.useCases.DeleteChatsByIdUseCase
import com.kogen.giraffe.ui.features.chatList.domain.useCases.LoadChatListUseCase
import com.kogen.giraffe.ui.features.restCallList.domain.useCases.DeleteRestCallsByIdUseCase
import com.kogen.giraffe.ui.features.restCallList.domain.useCases.LoadRestCallListUseCase
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Test

private fun chat(id: String, timestamp: Long = 1L, status: GiraffeChatStatus = GiraffeChatStatus.Ok) =
    GiraffeChat(
        id = id,
        url = "host/Service/Method",
        methodShortName = "Method",
        timestamp = timestamp,
        status = status,
        headers = emptyList(),
        messages = emptyList(),
    )

private fun restCall(id: String, timestamp: Long = 1L, status: GiraffeChatStatus = GiraffeChatStatus.Ok) =
    GiraffeRestCall(
        id = id,
        url = "host/path",
        httpMethod = "GET",
        timestamp = timestamp,
        status = status,
        httpStatusCode = 200,
        headers = emptyList(),
        messages = emptyList(),
    )

internal class ChatListViewModelTest : AbstractChatListViewModelTest() {

    // Seed shared by every generated per-Action test below - just enough content (one gRPC chat,
    // one REST call) for the Action-dispatch behavior itself, not the flow-merging logic (which
    // has its own dedicated tests further down, each building a separate ViewModel instance with
    // its own seed instead, same reason as ChatDetailsViewModelTest/RestCallDetailsViewModelTest).
    private val chats = MutableStateFlow(listOf(chat("chat-1")))
    private val restCalls = MutableStateFlow(listOf(restCall("call-1")))

    override val loadChatListUseCase: LoadChatListUseCase = mockk {
        coEvery { execute() } returns chats
    }
    override val loadRestCallListUseCase: LoadRestCallListUseCase = mockk {
        coEvery { execute() } returns restCalls
    }

    override fun createSelectChat() = ChatListAction.SelectChat("chat-1", isSelected = true)

    override suspend fun verifySelectChat(state: ChatListState) {
        assertThat(state.selectedIds).contains("chat-1")
    }

    override suspend fun verifySelectAllChats(state: ChatListState) {
        // Neither seed entry is InProgress, so SelectAllChats picks up both.
        assertThat(state.selectedIds).containsExactly("chat-1", "call-1")
    }

    override fun arrangeUnSelectAllChats() {
        viewModel.dispatch(ChatListAction.SelectChat("chat-1", isSelected = true))
    }

    override suspend fun verifyUnSelectAllChats(state: ChatListState) {
        assertThat(state.selectedIds).isEmpty()
    }

    override fun createShowDetails() = ChatListAction.ShowDetails(GiraffeLogEntry.Grpc(chat("chat-7")))

    override suspend fun verifyShowDetails(state: ChatListState) {
        assertThat(awaitEffect()).isEqualTo(ChatListEffect.NavigateToChatDetails("chat-7"))
    }

    override fun arrangeDeleteChats() {
        viewModel.dispatch(ChatListAction.SelectChat("chat-1", isSelected = true))
        viewModel.dispatch(ChatListAction.SelectChat("call-1", isSelected = true))
    }

    override suspend fun verifyDeleteChats(state: ChatListState) {
        coVerify(exactly = 1) { deleteChatsByIdUseCase.execute(listOf("chat-1")) }
        coVerify(exactly = 1) { deleteRestCallsByIdUseCase.execute(listOf("call-1")) }
    }

    @Test
    fun `DeleteChats skips a use case entirely when nothing of its type is selected`() = runTest(dispatcher) {
        viewModel.dispatch(ChatListAction.SelectChat("chat-1", isSelected = true))

        viewModel.dispatch(ChatListAction.DeleteChats)
        viewModel.awaitIdle()

        coVerify(exactly = 1) { deleteChatsByIdUseCase.execute(listOf("chat-1")) }
        coVerify(exactly = 0) { deleteRestCallsByIdUseCase.execute(any()) }
    }

    /**
     * [ChatListViewModel] derives its whole [ChatListState.entries] list from continuously
     * collecting both use cases' flows in `init {}` - the generated base's own mocks have no
     * override hook for what those flows emit *before* the ambient seed above, so the flow-merge
     * behavior itself (as opposed to what an Action does to the resulting state) needs its own
     * freshly-built instance per scenario instead of the inherited [viewModel].
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun mergeScenario(block: suspend (chats: MutableStateFlow<List<GiraffeChat>>, restCalls: MutableStateFlow<List<GiraffeRestCall>>, vm: ChatListViewModel) -> Unit) {
        val dispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) {
                val chats = MutableStateFlow<List<GiraffeChat>>(emptyList())
                val restCalls = MutableStateFlow<List<GiraffeRestCall>>(emptyList())
                val vm = ChatListViewModel(
                    mockk<LoadChatListUseCase> { coEvery { execute() } returns chats },
                    mockk<LoadRestCallListUseCase> { coEvery { execute() } returns restCalls },
                    mockk<DeleteChatsByIdUseCase>(relaxed = true),
                    mockk<DeleteRestCallsByIdUseCase>(relaxed = true),
                )
                dispatcher.scheduler.advanceUntilIdle()
                block(chats, restCalls, vm)
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `initial load merges gRPC chats and REST calls into one list`() = mergeScenario { chats, restCalls, vm ->
        chats.value = listOf(chat("chat-1"))
        restCalls.value = listOf(restCall("call-1"))

        assertThat(vm.state.value.entries.map { it.id }).containsExactly("chat-1", "call-1")
    }

    @Test
    fun `entries are sorted by timestamp, most recent first, across both sources`() = mergeScenario { chats, restCalls, vm ->
        chats.value = listOf(chat("chat-old", timestamp = 1L), chat("chat-new", timestamp = 30L))
        restCalls.value = listOf(restCall("call-mid", timestamp = 20L))

        assertThat(vm.state.value.entries.map { it.id })
            .containsExactly("chat-new", "call-mid", "chat-old")
            .inOrder()
    }

    @Test
    fun `SelectAllChats selects every entry that is not still in progress, gRPC and REST alike`() = mergeScenario { chats, restCalls, vm ->
        chats.value = listOf(
            chat("chat-done", status = GiraffeChatStatus.Ok),
            chat("chat-pending", status = GiraffeChatStatus.InProgress),
        )
        restCalls.value = listOf(
            restCall("call-failed", status = GiraffeChatStatus.Error),
            restCall("call-pending", status = GiraffeChatStatus.InProgress),
        )

        vm.dispatch(ChatListAction.SelectAllChats)

        assertThat(vm.state.value.selectedIds).containsExactly("chat-done", "call-failed")
    }
}
