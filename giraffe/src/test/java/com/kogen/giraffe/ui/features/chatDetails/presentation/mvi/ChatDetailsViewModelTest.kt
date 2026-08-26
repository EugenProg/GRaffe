package com.kogen.giraffe.ui.features.chatDetails.presentation.mvi

import com.google.common.truth.Truth.assertThat
import com.kogen.giraffe.ui.common.domain.models.GiraffeChat
import com.kogen.giraffe.ui.common.domain.models.GiraffeChatStatus
import com.kogen.giraffe.ui.common.presentation.AudioPlaybackState
import com.kogen.giraffe.ui.common.presentation.AudioPlayer
import com.kogen.giraffe.ui.features.chatDetails.domain.useCases.LoadChatDetailsUseCase
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Test

internal class ChatDetailsViewModelTest : AbstractChatDetailsViewModelTest() {

    private val audioState = MutableStateFlow(AudioPlaybackState())
    override val audioPlayer: AudioPlayer = mockk(relaxed = true) {
        every { state } returns audioState
    }

    override suspend fun verifyShowRequestDetail(state: ChatDetailsState) {
        assertThat(state.showRequestDetails).isTrue()
    }

    override fun arrangeHideRequestDetail() {
        viewModel.dispatch(ChatDetailsAction.ShowRequestDetail)
    }

    override suspend fun verifyHideRequestDetail(state: ChatDetailsState) {
        assertThat(state.showRequestDetails).isFalse()
    }

    override suspend fun verifyNavigateBack(state: ChatDetailsState) {
        assertThat(awaitEffect()).isEqualTo(ChatDetailsEffect.NavigateBack)
    }

    // Not currently playing anything - the base scenario. The other two PlayAudio branches
    // (already playing the same file / a different one) need their own audioPlayback setup per
    // scenario, so they're exercised as their own tests below instead of forced through this
    // one shared arrange/verify pair.
    override fun createPlayAudio() = ChatDetailsAction.PlayAudio("a.wav")

    override suspend fun verifyPlayAudio(state: ChatDetailsState) {
        verify(exactly = 1) { audioPlayer.play("a.wav") }
        verify(exactly = 0) { audioPlayer.pause() }
    }

    override fun createSeekAudio() = ChatDetailsAction.SeekAudio(1500)

    override suspend fun verifySeekAudio(state: ChatDetailsState) {
        verify(exactly = 1) { audioPlayer.seekTo(1500) }
    }

    override fun createLoadChatDetails() = ChatDetailsAction.LoadChatDetails("chat-9")

    override suspend fun verifyLoadChatDetails(state: ChatDetailsState) {
        coVerify(exactly = 1) { loadChatDetailsUseCase.execute("chat-9") }
    }

    override fun createShowImage() = ChatDetailsAction.ShowImage("a.png")

    override suspend fun verifyShowImage(state: ChatDetailsState) {
        assertThat(awaitEffect()).isEqualTo(ChatDetailsEffect.ShowImage("a.png"))
    }

    override fun createShowVideo() = ChatDetailsAction.ShowVideo("a.mp4")

    override suspend fun verifyShowVideo(state: ChatDetailsState) {
        assertThat(awaitEffect()).isEqualTo(ChatDetailsEffect.ShowVideo("a.mp4"))
    }

    override fun createShowPdf() = ChatDetailsAction.ShowPdf("a.pdf")

    override suspend fun verifyShowPdf(state: ChatDetailsState) {
        assertThat(awaitEffect()).isEqualTo(ChatDetailsEffect.ShowPdf("a.pdf"))
    }

    @Test
    fun `PlayAudio pauses when the same file is already playing`() = runTest(dispatcher) {
        audioState.value = AudioPlaybackState(filePath = "a.wav", isPlaying = true)

        viewModel.dispatch(ChatDetailsAction.PlayAudio("a.wav"))

        verify(exactly = 1) { audioPlayer.pause() }
        verify(exactly = 0) { audioPlayer.play(any()) }
    }

    @Test
    fun `PlayAudio switches tracks instead of pausing when a different file is requested`() = runTest(dispatcher) {
        audioState.value = AudioPlaybackState(filePath = "a.wav", isPlaying = true)

        viewModel.dispatch(ChatDetailsAction.PlayAudio("b.wav"))

        verify(exactly = 1) { audioPlayer.play("b.wav") }
        verify(exactly = 0) { audioPlayer.pause() }
    }

    @Test
    fun `onCleared pauses (not releases) the shared audio player`() {
        // audioPlayer is a shared singleton also used by RestCallDetailsViewModel - onCleared
        // must not release it, since a different, still-visible details screen might own it.
        viewModel.callOnCleared()

        verify(exactly = 1) { audioPlayer.pause() }
        verify(exactly = 0) { audioPlayer.release() }
    }

    /**
     * [ChatDetailsViewModel] derives part of its state from continuously collecting
     * [LoadChatDetailsUseCase.chatDetails] in `init {}`, started the moment it's constructed -
     * the generated base's own `loadChatDetailsUseCase` mock has no override hook to control what
     * that flow emits before construction, so this one test builds its own instance instead of
     * using the inherited [viewModel].
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `mirrors the use case's chat and the audio player's playback state`() {
        val dispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) {
                val chatDetailsFlow = MutableStateFlow<GiraffeChat?>(null)
                val ownAudioState = MutableStateFlow(AudioPlaybackState())
                val ownLoadChatDetailsUseCase = mockk<LoadChatDetailsUseCase>(relaxed = true) {
                    every { chatDetails } returns chatDetailsFlow
                }
                val ownAudioPlayer = mockk<AudioPlayer>(relaxed = true) {
                    every { state } returns ownAudioState
                }
                val vm = ChatDetailsViewModel(ownLoadChatDetailsUseCase, ownAudioPlayer)

                chatDetailsFlow.value = GiraffeChat(
                    id = "chat-1",
                    url = "host/Service/Method",
                    methodShortName = "Method",
                    timestamp = 1L,
                    status = GiraffeChatStatus.Ok,
                    headers = emptyList(),
                    messages = emptyList(),
                )
                assertThat(vm.state.value.chat?.id).isEqualTo("chat-1")

                ownAudioState.value = AudioPlaybackState(filePath = "a.wav", isPlaying = true)
                assertThat(vm.state.value.audioPlayback.filePath).isEqualTo("a.wav")
                assertThat(vm.state.value.audioPlayback.isPlaying).isTrue()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }

}

private fun ChatDetailsViewModel.callOnCleared() {
    val method = this.javaClass.getDeclaredMethod("onCleared")
    method.isAccessible = true
    method.invoke(this)
}
