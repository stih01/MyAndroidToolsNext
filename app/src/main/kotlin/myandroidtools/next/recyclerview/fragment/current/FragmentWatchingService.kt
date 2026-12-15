package myandroidtools.next.recyclerview.fragment.current

import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.text.ClipboardManager
import android.text.TextUtils
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.View.OnTouchListener
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.preference.PreferenceManager
import myandroidtools.next.R
import myandroidtools.next.helper.Utils
import com.topjohnwu.superuser.Shell
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.lang.Boolean
import java.util.Objects
import java.util.regex.Pattern
import kotlin.AutoCloseable
import kotlin.Float
import kotlin.Int
import kotlin.Long
import kotlin.String
import kotlin.toString

class FragmentWatchingService : Service() {
    private var mWindowManager: WindowManager? = null
    private var mWindowContext: Context? = null
    private var mParamsFragment: WindowManager.LayoutParams? = null
    private var mFragmentTv: TextView? = null
    private var sharedPreferences: SharedPreferences? = null
    private var mStatusbarHeight = 0
    private var screenReceiver: BroadcastReceiver? = null
    private var timeReceiver: BroadcastReceiver? = null
    private var textsizeReceiver: BroadcastReceiver? = null
    private var moveReceiver: BroadcastReceiver? = null
    private var mHandler: Handler? = null
    private var mHandlerThread: HandlerThread? = null
    private var mUIHandler: Handler? = null
    private var EMPTY_MESSAGE: String? = null
    private var delayTime = 0

    // For Activity
    private var mActivityTv: TextView? = null
    private var mParamsActivity: WindowManager.LayoutParams? = null
    private var isShowFragment = false

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true

        EMPTY_MESSAGE = getString(R.string.current_fragment_empty)
        mStatusbarHeight = this.statusBarHeight

        // Сервис работает с ApplicationContext, который не связан с дисплеем,
        // поэтому createWindowContext напрямую вызвать нельзя
        // (UnsupportedOperationException). Сначала создаём display context от
        // дисплея по умолчанию, а уже от него — WindowContext.
        val displayManager = getSystemService(DISPLAY_SERVICE) as DisplayManager
        val windowContext = createDisplayContext(
            displayManager.getDisplay(Display.DEFAULT_DISPLAY)
        ).createWindowContext(
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null
        )
        mWindowContext = windowContext

        mWindowManager = if (Utils.isTestForWindowManager) {
            windowContext.getSystemService(WINDOW_SERVICE) as WindowManager?
        } else {
            windowContext.getSystemService(WINDOW_SERVICE) as WindowManager?
        }

        mUIHandler = object : Handler(Looper.getMainLooper()) {
            override fun handleMessage(msg: Message) {
                super.handleMessage(msg)
                when (msg.what) {
                    MSG_FAILED_ROOT -> {
                        Toast.makeText(
                            applicationContext,
                            R.string.failed_to_gain_root,
                            Toast.LENGTH_SHORT
                        ).show()
                        stopSelf()
                    }

                    MSG_ACTIVITY -> {
                        if (mActivityTv == null) {
                            return
                        }
                        if (msg.obj == null || msg.obj.toString().isEmpty()) {
                            mActivityTv!!.text = ""
                        } else {
                            mActivityTv!!.text = msg.obj.toString()
                        }
                    }

                    MSG_FRAGMENT -> {
                        if (mFragmentTv == null) {
                            return
                        }
                        if (msg.obj == null || msg.obj.toString().isEmpty()) {
                            mFragmentTv!!.text = EMPTY_MESSAGE
                        } else {
                            mFragmentTv!!.text = msg.obj.toString()
                        }
                    }
                }
            }
        }

        mHandlerThread = HandlerThread("current_fragment")
        mHandlerThread!!.start()
        mHandler = object : Handler(mHandlerThread!!.getLooper()) {
            override fun handleMessage(msg: Message) {
                super.handleMessage(msg)
                val command = if (isShowFragment) {
                    COMMAND_FRAGMENT_ALL
                } else {
                    COMMAND_FRAGMENT_ACTIVITY
                }

                Shell.cmd(command).submit(object : Shell.ResultCallback {
                    override fun onResult(result: Shell.Result) {
                        val output = result.out
                        val exitCode = result.code
                        if (mHandler == null) {
                            return
                        }


                        if (Utils.isDebugForUser) {
                            val file =
                                File(externalCacheDir.toString() + File.separator + "current_fragment_result")

                            if (!file.exists()) {
                                try {
                                    file.createNewFile()
                                } catch (e: IOException) {
                                    e.printStackTrace()
                                }
                            }

                            var fos: FileOutputStream? = null
                            try {
                                fos = FileOutputStream(file, true)
                                for (i in output.indices) {
                                    fos.write((output[i] + "\r\n").toByteArray())
                                }
                            } catch (e: IOException) {
                                e.printStackTrace()
                            } finally {
                                if (fos != null) {
                                    try {
                                        fos.close()
                                    } catch (e: IOException) {
                                        e.printStackTrace()
                                    }
                                }
                            }
                        }


                        mHandler!!.sendEmptyMessageDelayed(0, delayTime.toLong())
                        val sBuilder = StringBuilder()
                        if (exitCode < 0) {
                            Log.e(TAG, "Current Fragment err exitCode:$exitCode")
                        } else {
                            var currentSpace = -1
                            var foundNum = false
                            var currentString: String? = ""
                            var firstSpace = -1

                            val size = output.size
                            var curActivityLine = 0
                            // Для API 30+ порядок Activity всегда обратный в dumpsys
                            for (i in size - 1 downTo 0) {
                                val line = output[i].trim { it <= ' ' }
                                if (line.startsWith("ACTIVITY ")) {
                                    curActivityLine = i
                                    break
                                }
                            }

                            for (i in curActivityLine..<size) {
                                val line = output[i]
                                if (curActivityLine == i) {
                                    val aLabel = parseLine(line)
                                    if ("" == aLabel) {
                                        Log.e(
                                            TAG,
                                            "$i,First line not match activity, isShowF:$isShowFragment,line:$line"
                                        )
                                    }

                                    val message = mUIHandler!!.obtainMessage(MSG_ACTIVITY)
                                    message.obj = aLabel
                                    mUIHandler!!.sendMessage(message)

                                    if (!isShowFragment) {
                                        break
                                    }
                                    continue
                                }

                                if (line.trim { it <= ' ' }.startsWith("#")) {
                                    val matcher = Pattern.compile(PATTERN_FOR_NUM).matcher(line)
                                    if (matcher.matches()) {
                                        currentSpace =
                                            Objects.requireNonNull(matcher.group(1)).length
                                        if (firstSpace < 0) {
                                            firstSpace = currentSpace
                                        }

                                        foundNum = true
                                        currentString = matcher.group(3)
                                    }
                                } else {
                                    if (!foundNum) {
                                        continue
                                    }

                                    val matcher = Pattern.compile(PATTERN_FOR_STATE).matcher(line)
                                    if (matcher.matches()) {
                                        val state =
                                            Objects.requireNonNull(matcher.group(1))
                                                .toInt()

                                        if (state > 1) {
                                            if (!TextUtils.isEmpty(sBuilder)) {
                                                sBuilder.append("\r\n")
                                            }
                                            if (!TextUtils.isEmpty(currentString)) {
                                                for (j in 0..<currentSpace - firstSpace) {
                                                    sBuilder.append(" ")
                                                }
                                                sBuilder.append(currentString)
                                            }
                                        }
                                        foundNum = false
                                    }
                                }
                            }
                        }

                        if (TextUtils.isEmpty(sBuilder)) {
                            mUIHandler!!.sendEmptyMessage(MSG_FRAGMENT)
                        } else {
                            val message = mUIHandler!!.obtainMessage(MSG_FRAGMENT)
                            message.obj = sBuilder.toString()
                            mUIHandler!!.sendMessage(message)
                        }
                    }


                    fun parseLine(line: String): String {
                        var result = ""
                        val index = line.indexOf("ACTIVITY")
                        if (index >= 0) {
                            val length = line.length
                            var start = index + "ACTIVITY".length
                            var find = false
                            for (i in start..<length) {
                                if (' ' == line[i]) {
                                    continue
                                }
                                start = i
                                find = true
                                break
                            }
                            if (find) {
                                val end = line.indexOf(" ", start)
                                if (end >= 0) {
                                    result = line.substring(start, end)

                                    val slash = result.indexOf("/")
                                    if (slash >= 1 && slash < result.length - 1) {
                                        val pkg = result.substring(0, slash)
                                        val cls = result.substring(slash + 1)
                                        result = if (cls.startsWith(".")) {
                                            pkg + SEPERATE_MARK + pkg + cls
                                        } else {
                                            pkg + SEPERATE_MARK + cls
                                        }
                                    }
                                }
                            }
                        }
                        return result
                    }
                })
            }
        }

        // Настройки читаем на фоновом потоке: вызов getDefaultSharedPreferences
        // каждый раз выполняет ensurePrivateDirExists() -> File.exists(), что на
        // главном потоке даёт StrictMode DiskReadViolation (даже если префы уже
        // прогреты в памяти). После загрузки достраиваем UI на главном потоке.
        Handler(mHandlerThread!!.getLooper()).post {
            val preferences = PreferenceManager.getDefaultSharedPreferences(this)
            val loadedDelayTime = preferences.getInt("current_fragment_interval", 1500)
            val showFragment = preferences.getBoolean("current_fragment_show", false)
            Handler(Looper.getMainLooper()).post {
                if (mUIHandler == null) {
                    // Сервис уже остановлен — окна создавать не нужно.
                    return@post
                }
                sharedPreferences = preferences
                delayTime = loadedDelayTime
                isShowFragment = showFragment

                if (isShowFragment) {
                    initFragmentUI()
                }

                initActivityUI()

                if (Boolean.FALSE == Shell.isAppGrantedRoot()) {
                    Toast.makeText(
                        applicationContext,
                        R.string.failed_to_gain_root,
                        Toast.LENGTH_SHORT
                    ).show()
                    if (mUIHandler != null) {
                        mUIHandler!!.sendEmptyMessage(MSG_FAILED_ROOT)
                    }
                } else {
                    if (mHandler != null) {
                        mHandler!!.sendEmptyMessageDelayed(0, 100)
                    }
                }
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun initFragmentUI() {
        mParamsFragment = initParams()
        val winHeight = resources.displayMetrics.heightPixels
        mParamsFragment!!.x = sharedPreferences!!.getInt("current_fragment_x", 60)
        mParamsFragment!!.y =
            sharedPreferences!!.getInt("current_fragment_y", (winHeight - mStatusbarHeight) shr 1)

        mFragmentTv = TextView(mWindowContext)
        mFragmentTv!!.setPadding(20, 20, 20, 20)
        mFragmentTv!!.setBackgroundResource(R.drawable.floating_round_bg)
        mFragmentTv!!.setTextColor(
            ContextCompat.getColor(applicationContext, android.R.color.white)
        )
        mFragmentTv!!.textSize =
            sharedPreferences!!.getInt("current_activity_textsize", 14).toFloat()
        mFragmentTv!!.text = EMPTY_MESSAGE

        mFragmentTv!!.setOnTouchListener(object : OnTouchListener {
            var lastX: Float = 0f
            var lastY: Float = 0f

            override fun onTouch(v: View?, event: MotionEvent): kotlin.Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        lastX = event.x
                        lastY = event.y
                    }

                    MotionEvent.ACTION_MOVE -> {
                        mParamsFragment!!.x = (event.rawX - lastX).toInt()
                        mParamsFragment!!.y = (event.rawY - lastY - mStatusbarHeight).toInt()
                        mWindowManager!!.updateViewLayout(mFragmentTv, mParamsFragment)
                    }

                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {}
                }
                return false
            }
        })

        mWindowManager!!.addView(mFragmentTv, mParamsFragment)
    }

    private fun initParams(): WindowManager.LayoutParams {
        val mParams = WindowManager.LayoutParams()
        mParams.width = WindowManager.LayoutParams.WRAP_CONTENT
        mParams.height = WindowManager.LayoutParams.WRAP_CONTENT
        mParams.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        mParams.format = PixelFormat.RGBA_8888

        mParams.gravity = Gravity.START or Gravity.TOP
        mParams.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY

        val moveEnable = sharedPreferences!!.getBoolean("current_move", true)
        updateParamsForMove(moveEnable, mParams)

        return mParams
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun initActivityUI() {
        mParamsActivity = initParams()
        val defaultX = resources.displayMetrics.widthPixels
        mParamsActivity!!.x = sharedPreferences!!.getInt("current_activity_x", defaultX)
        mParamsActivity!!.y = sharedPreferences!!.getInt("current_activity_y", 0)


        mActivityTv = TextView(mWindowContext)
        mActivityTv!!.setBackgroundResource(R.drawable.floating_round_bg)
        mActivityTv!!.textSize =
            sharedPreferences!!.getInt("current_activity_textsize", 14).toFloat()
        mActivityTv!!.setPadding(16, 12, 16, 12)
        mActivityTv!!.setTextColor(
            ContextCompat.getColor(applicationContext, android.R.color.white)
        )

        mActivityTv!!.setOnTouchListener(object : OnTouchListener {
            var lastX: Float = 0f
            var lastY: Float = 0f

            override fun onTouch(v: View?, event: MotionEvent): kotlin.Boolean {
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        lastX = event.x
                        lastY = event.y
                    }

                    MotionEvent.ACTION_MOVE -> {
                        mParamsActivity!!.x = (event.rawX - lastX).toInt()
                        mParamsActivity!!.y = (event.rawY - lastY - mStatusbarHeight).toInt()
                        mWindowManager!!.updateViewLayout(mActivityTv, mParamsActivity)
                    }

                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {}
                }
                return false
            }
        })
        mActivityTv!!.setOnClickListener(object : View.OnClickListener {
            private var count = 2
            private var lastTime: Long = 0

            override fun onClick(v: View?) {
                val current = System.currentTimeMillis()
                if (current - lastTime < 500) {
                    count--
                    if (count <= 0) {
                        val clipboardManager =
                            getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                        var text: String?
                        if (!TextUtils.isEmpty(mActivityTv!!.getText())) {
                            text = mActivityTv!!.getText().toString()
                            text = text.replace("\r\n", "")
                        } else {
                            text = ""
                        }

                        clipboardManager.text = text
                        Toast.makeText(
                            applicationContext,
                            R.string.copy_toast,
                            Toast.LENGTH_SHORT
                        ).show()
                        count = 2
                    }
                } else if (count != 2) {
                    count = 2
                }
                lastTime = current
            }
        })

        mWindowManager!!.addView(mActivityTv, mParamsActivity)

        registerReceivers()
    }

    private fun registerReceivers() {
        val localBroadcastManager = LocalBroadcastManager.getInstance(this)

        screenReceiver = object : BroadcastReceiver() {
            private var hasKeyguard = false

            override fun onReceive(context: Context?, intent: Intent) {
                val action = intent.action
                if (Intent.ACTION_SCREEN_OFF == action) {
                    mHandler!!.removeCallbacksAndMessages(null)
                } else if (Intent.ACTION_USER_PRESENT == action) {
                    mHandler!!.sendEmptyMessageDelayed(0, delayTime.toLong())
                    if (hasKeyguard) {
                        mHandler!!.sendEmptyMessageDelayed(0, delayTime.toLong())
                        hasKeyguard = false
                    }
                } else if (Intent.ACTION_SCREEN_ON == action) {
                    val keyguardManager = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
                    hasKeyguard = keyguardManager.isKeyguardLocked
                    if (!hasKeyguard) {
                        mHandler!!.sendEmptyMessageDelayed(0, delayTime.toLong())
                    }
                }
            }
        }
        val intentFilter = IntentFilter()
        intentFilter.addAction(Intent.ACTION_SCREEN_OFF)
        intentFilter.addAction(Intent.ACTION_SCREEN_ON)
        intentFilter.addAction(Intent.ACTION_USER_PRESENT)
        registerReceiver(screenReceiver, intentFilter)

        timeReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent) {
                delayTime = intent.getIntExtra("num", 0)
            }
        }
        localBroadcastManager.registerReceiver(timeReceiver!!, IntentFilter(ACTION_FRAGMENT_TIME))

        textsizeReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent) {
                if (mFragmentTv != null) {
                    mFragmentTv!!.textSize = intent.getIntExtra("textsize", 14).toFloat()
                }
                if (mActivityTv != null) {
                    mActivityTv!!.textSize = intent.getIntExtra("textsize", 14).toFloat()
                }
            }
        }
        localBroadcastManager.registerReceiver(
            textsizeReceiver!!,
            IntentFilter(Utils.ACTION_ACTIVITY_TEXTSIZE)
        )

        moveReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent) {
                val enable = intent.getBooleanExtra("enable", false)
                if (mParamsActivity != null) {
                    updateParamsForMove(enable, mParamsActivity!!)
                    mWindowManager!!.updateViewLayout(mActivityTv, mParamsActivity)
                }

                if (mParamsFragment != null) {
                    updateParamsForMove(enable, mParamsFragment!!)
                    mWindowManager!!.updateViewLayout(mFragmentTv, mParamsFragment)
                }
                if (!enable) {
                    savePosition()
                }
            }
        }
        localBroadcastManager.registerReceiver(
            moveReceiver!!,
            IntentFilter(Utils.ACTION_ACTIVITY_MOVE)
        )
    }

    private fun updateParamsForMove(moveable: kotlin.Boolean, params: WindowManager.LayoutParams) {
        if (moveable) {
            params.flags =
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        } else {
            params.flags =
                (WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        savePosition()
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false

        savePosition()

        if (mFragmentTv != null) {
            mWindowManager!!.removeView(mFragmentTv)
        }
        if (mActivityTv != null) {
            mWindowManager!!.removeView(mActivityTv)
        }

        mWindowManager = null
        mFragmentTv = null
        mActivityTv = null
        mParamsFragment = null
        mParamsActivity = null
        sharedPreferences = null
        if (screenReceiver != null) {
            unregisterReceiver(screenReceiver)
            screenReceiver = null
        }
        if (timeReceiver != null) {
            LocalBroadcastManager.getInstance(this).unregisterReceiver(timeReceiver!!)
            timeReceiver = null
        }
        if (textsizeReceiver != null) {
            LocalBroadcastManager.getInstance(this).unregisterReceiver(textsizeReceiver!!)
            textsizeReceiver = null
        }
        if (moveReceiver != null) {
            LocalBroadcastManager.getInstance(this).unregisterReceiver(moveReceiver!!)
            moveReceiver = null
        }
        mHandler!!.removeCallbacksAndMessages(null)
        mHandler = null
        mHandlerThread!!.quit()

        // WindowContext реализует AutoCloseable — закрываем, чтобы освободить
        // связанные с ним ресурсы и избежать утечки контекста.
        (mWindowContext as? AutoCloseable)?.close()
        mWindowContext = null
    }

    private fun savePosition() {
        sharedPreferences!!.edit {
            if (mParamsActivity != null) {
                putInt("current_activity_x", mParamsActivity!!.x)
                    .putInt("current_activity_y", mParamsActivity!!.y)
            }
            if (mParamsFragment != null) {
                putInt("current_fragment_x", mParamsFragment!!.x)
                    .putInt("current_fragment_y", mParamsFragment!!.y)
            }
        }
    }

    private val statusBarHeight: Int
        get() {
            @SuppressLint("InternalInsetResource") val resourceId =
                resources.getIdentifier("status_bar_height", "dimen", "android")
            return if (resourceId > 0) {
                resources.getDimensionPixelOffset(resourceId)
            } else {
                0
            }
        }

    companion object {
        const val ACTION_FRAGMENT_TIME: String = "ACTION_FRAGMENT_TIME"
        private const val TAG = "FragmentWatchingService"
        private const val COMMAND_FRAGMENT_ACTIVITY =
            "dumpsys activity top | grep -E \" *ACTIVITY +([^ ]+)\""
        private const val COMMAND_FRAGMENT_ALL =
            "dumpsys activity top | grep -E \" *ACTIVITY +([^ ]+)|#[0-9]{1,}: .+{|mState=[0-9]\""
        private const val PATTERN_FOR_NUM = "( +)#(\\d+): +(\\w+)\\{\\w+ #\\d+ .+\\}"
        private const val PATTERN_FOR_STATE = " +mState=(\\d)+ [\\S ]+"
        private const val SEPERATE_MARK = "/\r\n"
        private const val MSG_FAILED_ROOT = 1
        private const val MSG_ACTIVITY = 2
        private const val MSG_FRAGMENT = 3

        @JvmField
        var isRunning: kotlin.Boolean = false
    }
}
