package com.kogen.giraffe.ui.features.restCallDetails.presentation.mvi

import com.google.common.truth.Truth.assertThat
import com.kogen.giraffe.ui.common.domain.models.GiraffeChatStatus
import com.kogen.giraffe.ui.common.domain.models.GiraffeRestCall
import com.kogen.giraffe.ui.common.presentation.AudioPlaybackState
import com.kogen.giraffe.ui.common.presentation.AudioPlayer
import com.kogen.giraffe.ui.features.restCallDetails.domain.useCases.LoadRestCallDetailsUseCase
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

internal class RestCallDetailsViewModelTest : AbstractRestCallDetailsViewModelTest() {

    private val audioState = MutableStateFlow(AudioPlaybackState())
    override val audioPlayer: AudioPlayer = mockk(relaxed = true) {
        every { state } returns audioState
    }

    @Test
    fun `starts on the Request tab with both header drawers closed`() {
        assertThat(viewModel.state.value.selectedTab).isEqualTo(RestCallTab.Request)
        assertThat(viewModel.state.value.showRequestHeaders).isFalse()
        assertThat(viewModel.state.value.showResponseHeaders).isFalse()
    }

    override fun createSelectTab() = RestCallDetailsAction.SelectTab(RestCallTab.Response)

    override suspend fun verifySelectTab(state: RestCallDetailsState) {
        assertThat(state.selectedTab).isEqualTo(RestCallTab.Response)
    }

    override suspend fun verifyShowRequestHeaders(state: RestCallDetailsState) {
        assertThat(state.showRequestHeaders).isTrue()
        assertThat(state.showResponseHeaders).isFalse()
    }

    override fun arrangeHideRequestHeaders() {
        viewModel.dispatch(RestCallDetailsAction.ShowRequestHeaders)
    }

    override suspend fun verifyHideRequestHeaders(state: RestCallDetailsState) {
        assertThat(state.showRequestHeaders).isFalse()
    }

    override suspend fun verifyShowResponseHeaders(state: RestCallDetailsState) {
        assertThat(state.showResponseHeaders).isTrue()
        assertThat(state.showRequestHeaders).isFalse()
    }

    override fun arrangeHideResponseHeaders() {
        viewModel.dispatch(RestCallDetailsAction.ShowResponseHeaders)
    }

    override suspend fun verifyHideResponseHeaders(state: RestCallDetailsState) {
        assertThat(state.showResponseHeaders).isFalse()
    }

    override suspend fun verifyNavigateBack(state: RestCallDetailsState) {
        assertThat(awaitEffect()).isEqualTo(RestCallDetailsEffect.NavigateBack)
    }

    // Not currently playing anything - the base scenario. The other two PlayAudio branches
    // (already playing the same file / a different one) need their own audioPlayback setup per
    // scenario, so they're exercised as their own tests below instead of forced through this
    // one shared arrange/verify pair.
    override fun createPlayAudio() = RestCallDetailsAction.PlayAudio("a.wav")

    override suspend fun verifyPlayAudio(state: RestCallDetailsState) {
        verify(exactly = 1) { audioPlayer.play("a.wav") }
        verify(exactly = 0) { audioPlayer.pause() }
    }

    override fun createSeekAudio() = RestCallDetailsAction.SeekAudio(1500)

    override suspend fun verifySeekAudio(state: RestCallDetailsState) {
        verify(exactly = 1) { audioPlayer.seekTo(1500) }
    }

    override fun createLoadRestCallDetails() = RestCallDetailsAction.LoadRestCallDetails("call-9")

    override suspend fun verifyLoadRestCallDetails(state: RestCallDetailsState) {
        coVerify(exactly = 1) { loadRestCallDetailsUseCase.execute("call-9") }
    }

    override fun createShowImage() = RestCallDetailsAction.ShowImage("a.png")

    override suspend fun verifyShowImage(state: RestCallDetailsState) {
        assertThat(awaitEffect()).isEqualTo(RestCallDetailsEffect.ShowImage("a.png"))
    }

    override fun createShowVideo() = RestCallDetailsAction.ShowVideo("a.mp4")

    override suspend fun verifyShowVideo(state: RestCallDetailsState) {
        assertThat(awaitEffect()).isEqualTo(RestCallDetailsEffect.ShowVideo("a.mp4"))
    }

    override fun createShowPdf() = RestCallDetailsAction.ShowPdf("a.pdf")

    override suspend fun verifyShowPdf(state: RestCallDetailsState) {
        assertThat(awaitEffect()).isEqualTo(RestCallDetailsEffect.ShowPdf("a.pdf"))
    }

    @Test
    fun `PlayAudio pauses when the same file is already playing`() = runTest(dispatcher) {
        audioState.value = AudioPlaybackState(filePath = "a.wav", isPlaying = true)

        viewModel.dispatch(RestCallDetailsAction.PlayAudio("a.wav"))

        verify(exactly = 1) { audioPlayer.pause() }
        verify(exactly = 0) { audioPlayer.play(any()) }
    }

    @Test
    fun `PlayAudio switches tracks instead of pausing when a different file is requested`() = runTest(dispatcher) {
        audioState.value = AudioPlaybackState(filePath = "a.wav", isPlaying = true)

        viewModel.dispatch(RestCallDetailsAction.PlayAudio("b.wav"))

        verify(exactly = 1) { audioPlayer.play("b.wav") }
        verify(exactly = 0) { audioPlayer.pause() }
    }

    @Test
    fun `onCleared pauses (not releases) the shared audio player`() {
        // audioPlayer is a shared singleton also used by ChatDetailsViewModel - onCleared must
        // not release it, since a different, still-visible details screen might own it.
        viewModel.callOnCleared()

        verify(exactly = 1) { audioPlayer.pause() }
        verify(exactly = 0) { audioPlayer.release() }
    }

    /**
     * [RestCallDetailsViewModel] derives part of its state from continuously collecting
     * [LoadRestCallDetailsUseCase.restCallDetails] in `init {}`, started the moment it's
     * constructed - the generated base's own `loadRestCallDetailsUseCase` mock has no override
     * hook to control what that flow emits before construction, so this one test builds its own
     * instance instead of using the inherited [viewModel].
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `mirrors the use case's call and the audio player's playback state`() {
        val dispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            runTest(dispatcher) {
                val restCallDetailsFlow = MutableStateFlow<GiraffeRestCall?>(null)
                val ownAudioState = MutableStateFlow(AudioPlaybackState())
                val ownLoadRestCallDetailsUseCase = mockk<LoadRestCallDetailsUseCase>(relaxed = true) {
                    every { restCallDetails } returns restCallDetailsFlow
                }
                val ownAudioPlayer = mockk<AudioPlayer>(relaxed = true) {
                    every { state } returns ownAudioState
                }
                val vm = RestCallDetailsViewModel(ownLoadRestCallDetailsUseCase, ownAudioPlayer)

                restCallDetailsFlow.value = GiraffeRestCall(
                    id = "call-1",
                    url = "host/path",
                    httpMethod = "GET",
                    timestamp = 1L,
                    status = GiraffeChatStatus.Ok,
                    httpStatusCode = 200,
                    headers = emptyList(),
                    messages = emptyList(),
                )
                assertThat(vm.state.value.call?.id).isEqualTo("call-1")

                ownAudioState.value = AudioPlaybackState(filePath = "a.wav", isPlaying = true)
                assertThat(vm.state.value.audioPlayback.filePath).isEqualTo("a.wav")
                assertThat(vm.state.value.audioPlayback.isPlaying).isTrue()
            }
        } finally {
            Dispatchers.resetMain()
        }
    }
}

private fun RestCallDetailsViewModel.callOnCleared() {
    val method = this.javaClass.getDeclaredMethod("onCleared")
    method.isAccessible = true
    method.invoke(this)
}
