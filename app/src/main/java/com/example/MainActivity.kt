package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.di.MyAiContainer
import com.example.ui.MyAiApp
import com.example.ui.MyAiViewModel
import com.example.ui.theme.MyAiTheme

class MainActivity : ComponentActivity() {

    private val container by lazy { MyAiContainer(applicationContext) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyAiTheme(darkTheme = true) {
                val myAiViewModel: MyAiViewModel = viewModel(
                    factory = MyAiViewModel.Factory(container.repository)
                )
                MyAiApp(viewModel = myAiViewModel)
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) {
            container.memoryMonitor.release()
        }
    }
}
