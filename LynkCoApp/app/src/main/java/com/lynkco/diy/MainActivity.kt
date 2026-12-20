package com.lynkco.diy

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.lynkco.diy.data.AutoSignScheduler
import com.lynkco.diy.data.StatusWorker
import com.lynkco.diy.ui.ConfirmCommandDialog
import com.lynkco.diy.ui.LoginScreen
import com.lynkco.diy.ui.MainShell
import com.lynkco.diy.ui.MainTab
import com.lynkco.diy.ui.MainViewModel
import com.lynkco.diy.ui.TAB_HOME
import com.lynkco.diy.ui.TAB_MEMBER
import com.lynkco.diy.ui.theme.LynkTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 后台每 15 分钟轮询一次车况（只读云端缓存，不唤醒车辆）
        StatusWorker.enqueue(applicationContext)
        // 自动签到：按总开关与用户设定的时间排下一次（成功→明天同一时间，失败→30 分钟重试）
        AutoSignScheduler.sync(applicationContext)

        setContent {
            LynkTheme {
                val vm: MainViewModel = viewModel()
                AppRoot(vm)
            }
        }
    }
}

@Composable
private fun AppRoot(vm: MainViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    // 通知点击（openMember=true）直接落到「签到」窗口
    val initialTab = rememberSaveable {
        if ((context as? android.app.Activity)?.intent?.getBooleanExtra("openMember", false) == true) TAB_MEMBER
        else TAB_HOME
    }
    // 登录页作为覆盖层（保留底部窗口与分页位置）
    var loginOpen by rememberSaveable { mutableStateOf(false) }

    // 调试钩子：adb shell am start -n com.lynkco.diy/.MainActivity --ez forceRenew true
    LaunchedEffect(Unit) {
        if ((context as? android.app.Activity)?.intent?.getBooleanExtra("forceRenew", false) == true) {
            vm.forceRenew()
        }
    }

    // 前台 60 秒轮询：repeatOnLifecycle 在退到后台时自动取消，不会偷跑耗电
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            vm.onForeground()
            while (isActive) {
                delay(60_000)
                vm.tick()
            }
        }
    }

    // 首次进入请求通知权限（Android 13+），用于后台轮询变化提醒与自动签到结果通知
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // 控车结果 Toast（一次性事件，由 toastSeq 驱动）
    LaunchedEffect(ui.toastSeq) {
        ui.toast?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            vm.consumeToast()
        }
    }

    // 未登录时首次进入自动弹出登录页（开源版无内置凭据，必须先登录自己的账号）
    LaunchedEffect(ui.loggedIn) {
        if (!ui.loggedIn) loginOpen = true
    }

    // 登录页打开时系统返回键先收起登录页
    BackHandler(enabled = loginOpen) { loginOpen = false }

    Box(Modifier.fillMaxSize()) {
        MainShell(
            vm = vm,
            ui = ui,
            initialTab = initialTab,
            onOpenLogin = { loginOpen = true },
            onMessage = { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() },
            backEnabled = !loginOpen,
        )
        if (loginOpen) {
            LoginScreen(
                onClose = { loginOpen = false },
                onSuccess = {
                    vm.onLoggedIn()
                    // 登录后立刻按设定时间排自动签到（若今天时间已过会马上补跑一次）
                    AutoSignScheduler.sync(context.applicationContext)
                    loginOpen = false
                },
                onMessage = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() },
            )
        }
    }

    ui.confirmTarget?.let { target ->
        ConfirmCommandDialog(
            command = target,
            onDismiss = vm::dismissConfirm,
            onConfirm = vm::confirm,
        )
    }
}
