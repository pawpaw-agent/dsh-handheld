package com.dshhandheld.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

/** 连接页重设计视觉回归：空闲 / 首次添加电脑表单 / 自动重试 / 已连接（浅/深色）。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [35], qualifiers = "w360dp-h1300dp-mdpi")
class NativeConnectScreenshotTest {
    private val roborazziOptions = RoborazziOptions(
        compareOptions = RoborazziOptions.CompareOptions(changeThreshold = 0.005f),
    )

    private val hostA = SshConfig(
        id = "a", name = "书房台式机", host = "192.168.1.10", port = 22, user = "xsj",
        authType = SshConfig.AUTH_PASSWORD, password = "secret",
    )
    private val hostB = SshConfig(
        id = "b", name = "工作室 Mac", host = "mac-studio.local", port = 2222, user = "xsj",
        authType = SshConfig.AUTH_KEY, keyPath = "/tmp/key", keyPass = "",
    )

    private fun baseState(): ConnectUiState = ConnectUiState(
        phase = ConnectPhase.Idle,
        hosts = listOf(hostA, hostB),
        activeHostId = "a",
        form = hostA.toConnectForm(),
        editingNewHost = false,
        formExpanded = false,
        autoConnect = true,
        notifyTurn = false,
        versionName = "0.2.0",
        hostHealth = mapOf(
            "a" to HostHealth.Record(okAt = 100L, err = ""),
            "b" to HostHealth.Record(okAt = 0L, err = "连接失败"),
        ),
    )

    private fun capture(name: String, dark: Boolean, state: ConnectUiState) {
        captureRoboImage("src/test/screenshots/" + name, roborazziOptions = roborazziOptions) {
            CompositionLocalProvider(LocalInspectionMode provides true) {
                DshMobileTheme(if (dark) DshThemeMode.Dark else DshThemeMode.Light) {
                    Box(Modifier.fillMaxSize().background(LocalDshPalette.current.bgBase)) {
                        NativeConnectScreen(state = state, actions = ConnectActions())
                    }
                }
            }
        }
    }

    @Test
    fun idleLight() = capture("connect_idle_light.png", false, baseState())

    @Test
    fun idleDark() = capture("connect_idle_dark.png", true, baseState())

    @Test
    fun onboardingLight() {
        capture(
            "connect_onboarding_light.png",
            false,
            ConnectUiState(
                phase = ConnectPhase.Idle,
                editingNewHost = true,
                formExpanded = true,
                autoConnect = true,
                versionName = "0.2.0",
            ),
        )
    }

    @Test
    fun onboardingDark() {
        capture(
            "connect_onboarding_dark.png",
            true,
            ConnectUiState(
                phase = ConnectPhase.Idle,
                editingNewHost = true,
                formExpanded = true,
                autoConnect = true,
                versionName = "0.2.0",
            ),
        )
    }

    @Test
    fun editLight() {
        capture("connect_edit_light.png", false, baseState().copy(formExpanded = true))
    }

    @Test
    fun editDark() {
        capture("connect_edit_dark.png", true, baseState().copy(formExpanded = true))
    }

    @Test
    fun errorsLight() {
        capture(
            "connect_errors_light.png",
            false,
            ConnectUiState(
                phase = ConnectPhase.Idle,
                editingNewHost = true,
                formExpanded = true,
                formErrors = ConnectFormErrors(
                    host = "请填写电脑地址",
                    user = "请填写登录账号",
                    password = "请填写电脑登录密码",
                ),
                notice = "请修正标红的连接信息",
                noticeIsError = true,
            ),
        )
    }

    @Test
    fun errorsDark() {
        capture(
            "connect_errors_dark.png",
            true,
            ConnectUiState(
                phase = ConnectPhase.Idle,
                editingNewHost = true,
                formExpanded = true,
                formErrors = ConnectFormErrors(
                    host = "请填写电脑地址",
                    user = "请填写登录账号",
                    password = "请填写电脑登录密码",
                ),
                notice = "请修正标红的连接信息",
                noticeIsError = true,
            ),
        )
    }

    @Test
    fun retryLight() {
        capture(
            "connect_retry_light.png",
            false,
            baseState().copy(
                phase = ConnectPhase.Retrying,
                retryAttempt = 2,
                retrySecondsLeft = 12,
                retryDialing = false,
                failureHint = "连不上这台电脑，请检查地址、账号和密码",
            ),
        )
    }

    @Test
    fun retryDark() {
        capture(
            "connect_retry_dark.png",
            true,
            baseState().copy(
                phase = ConnectPhase.Retrying,
                retryAttempt = 2,
                retrySecondsLeft = 12,
                retryDialing = false,
                failureHint = "连不上这台电脑，请检查地址、账号和密码",
            ),
        )
    }

    @Test
    fun connectedLight() {
        capture("connect_connected_light.png", false, baseState().copy(phase = ConnectPhase.Connected))
    }

    @Test
    fun connectedDark() {
        capture("connect_connected_dark.png", true, baseState().copy(phase = ConnectPhase.Connected))
    }
}
