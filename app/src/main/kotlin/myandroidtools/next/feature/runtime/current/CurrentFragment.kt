package myandroidtools.next.feature.runtime.current

import android.annotation.SuppressLint
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.SeekBar
import android.widget.SeekBar.OnSeekBarChangeListener
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.AppCompatSeekBar
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import kotlinx.coroutines.launch
import myandroidtools.next.MatApp
import myandroidtools.next.R
import myandroidtools.next.feature.runtime.current.FloatingPermissionDialogFragment.Companion.newInstance
import myandroidtools.next.core.ui.base.BaseFragment

class CurrentFragment : BaseFragment(), View.OnClickListener,
    CompoundButton.OnCheckedChangeListener {
    private var mActivitySwitch: SwitchCompat? = null
    private var mFragmentSwitch: SwitchCompat? = null
    private var mMoveSwitch: SwitchCompat? = null
    private var mFragmentTimeParent: View? = null
    private var mActivityTextsizeParent: View? = null
    private var mFragmentParent: View? = null
    private var mMoveParent: View? = null
    private var mFragmentTimeTv: TextView? = null
    private var sharedPreferences: SharedPreferences? = null
    private var mActSizeTv: TextView? = null
    private var mActSeekBar: AppCompatSeekBar? = null


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        getParentFragmentManager().setFragmentResultListener(
            "num_picker",
            this
        ) { requestKey: String?, bundle: Bundle? ->
            val num = bundle!!.getInt("num", 0)
            if (num < NumberPickerDialog.MIN_VALUE * 100 || num > NumberPickerDialog.MAX_VALUE * 100) {
                return@setFragmentResultListener
            }
            val view = getView()
            if (view != null) {
                val tv = view.findViewById<TextView>(R.id.current_fragment_time_summary)
                tv.text = num.toString()
            }

            val intent = Intent(FragmentWatchingService.ACTION_FRAGMENT_TIME)
            intent.putExtra("num", num)
            LocalBroadcastManager.getInstance(requireContext()).sendBroadcast(intent)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View? {
        return inflater.inflate(R.layout.fragment_current, container, false)
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        view.findViewById<View?>(R.id.current_activity_parent).setOnClickListener(this)
        mActivitySwitch = view.findViewById(R.id.current_activity_switch)
        mActivitySwitch!!.setOnCheckedChangeListener(this)
        mFragmentParent = view.findViewById(R.id.current_fragment_parent)
        mFragmentParent!!.setOnClickListener(this)
        mFragmentSwitch = view.findViewById(R.id.current_fragment_switch)
        mFragmentSwitch!!.setOnCheckedChangeListener(this)
        mActivityTextsizeParent = view.findViewById(R.id.current_activity_textsize_parent)

        mFragmentTimeParent = view.findViewById(R.id.current_fragment_time_parent)
        mFragmentTimeParent!!.setOnClickListener(this)

        mActSizeTv = view.findViewById(R.id.current_activity_textsize)
        mActSeekBar = view.findViewById(R.id.current_activity_seekbar)
        mActSeekBar!!.setOnSeekBarChangeListener(object : OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val newValue = progress + 5
                mActSizeTv!!.text = getString(R.string.textsize) + ": " + newValue

                sharedPreferences!!.edit {
                    putInt("current_activity_textsize", newValue)
                }

                val intent = Intent(FragmentWatchingService.ACTION_ACTIVITY_TEXTSIZE)
                intent.putExtra("textsize", newValue)
                LocalBroadcastManager.getInstance(requireContext()).sendBroadcast(intent)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
            }
        })

        mFragmentTimeTv = view.findViewById(R.id.current_fragment_time_summary)

        mMoveParent = view.findViewById(R.id.current_move_parent)
        mMoveParent!!.setOnClickListener(this)
        mMoveSwitch = view.findViewById(R.id.current_move_switch)

        initActionbar(0, getString(R.string.current))

        sharedPreferences = MatApp.getPrefs(requireContext())
        val interval = sharedPreferences!!.getInt(
            "current_fragment_interval",
            NumberPickerDialog.DEFAULT_VALUE * 100
        )
        mFragmentTimeTv!!.text = interval.toString()
        mActSeekBar!!.progress = sharedPreferences!!.getInt("current_activity_textsize", 14) - 5
        mMoveSwitch!!.setChecked(sharedPreferences!!.getBoolean("current_move", true))

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                FragmentWatchingService.runningFlow.collect { running ->
                    syncRunningState(running)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()

        mActivitySwitch!!.postDelayed({
            val ctx = context ?: return@postDelayed
            if (isAdded && !Settings.canDrawOverlays(ctx)) {
                val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
                intent.setData(("package:" + ctx.packageName).toUri())
                newInstance(getString(R.string.floating_permission_hint), intent)
                    .show(getChildFragmentManager(), "permission")
            }
        }, 500)

        syncRunningState(FragmentWatchingService.isRunning)
    }

    private fun syncRunningState(running: Boolean) {
        mActivitySwitch?.isChecked = running
        if (running) {
            if (mFragmentTimeParent!!.isGone) {
                mFragmentTimeParent!!.visibility = View.VISIBLE
            }
            if (mFragmentParent!!.isGone) {
                mFragmentParent!!.visibility = View.VISIBLE
                mFragmentSwitch!!.setChecked(
                    sharedPreferences!!.getBoolean(
                        "current_fragment_show",
                        false
                    )
                )
            }
            if (mActivityTextsizeParent!!.isGone) {
                mActivityTextsizeParent!!.visibility = View.VISIBLE
            }
            if (mMoveParent!!.isGone) {
                mMoveParent!!.visibility = View.VISIBLE
            }
        } else {
            if (mFragmentTimeParent!!.isVisible) {
                mFragmentTimeParent!!.visibility = View.GONE
            }
            if (mFragmentParent!!.isVisible) {
                mFragmentParent!!.visibility = View.GONE
            }
            if (mActivityTextsizeParent!!.isVisible) {
                mActivityTextsizeParent!!.visibility = View.GONE
            }
            if (mMoveParent!!.isVisible) {
                mMoveParent!!.visibility = View.GONE
            }
        }
    }

    @SuppressLint("NonConstantResourceId")
    override fun onClick(v: View) {
        val id = v.id
        if (id == R.id.current_activity_parent) {
            if (!Settings.canDrawOverlays(context)) {
                Toast.makeText(context, R.string.floating_permission_hint, Toast.LENGTH_SHORT)
                    .show()
            } else {
                handleActivity()
            }
        } else if (id == R.id.current_fragment_parent) {
            if (!Settings.canDrawOverlays(context)) {
                Toast.makeText(context, R.string.floating_permission_hint, Toast.LENGTH_SHORT)
                    .show()
            } else {
                handleFragment()
            }
        } else if (id == R.id.current_fragment_time_parent) {
            NumberPickerDialog().show(getParentFragmentManager(), "picker")
        } else if (id == R.id.current_move_parent) {
            val newState = !mMoveSwitch!!.isChecked
            sharedPreferences!!.edit {
                putBoolean("current_move", newState)
            }
            val intent = Intent(FragmentWatchingService.ACTION_ACTIVITY_MOVE)
            intent.putExtra("enable", newState)
            LocalBroadcastManager.getInstance(requireContext()).sendBroadcast(intent)
            mMoveSwitch!!.setChecked(newState)
        }
    }

    private fun handleActivity() {
        if (IS_REMOVE_ACCESSIBILITY_FOR_GOOGLE) {
            val newState = !mActivitySwitch!!.isChecked
            if (newState) {
                requireContext().stopService(
                    Intent(
                        context,
                        FragmentWatchingService::class.java
                    )
                )
                requireContext().startService(
                    Intent(
                        context,
                        FragmentWatchingService::class.java
                    )
                )
            } else {
                requireContext().stopService(
                    Intent(
                        context,
                        FragmentWatchingService::class.java
                    )
                )
            }
            mActivitySwitch!!.setChecked(newState)
        }
    }


    private fun handleFragment() {
        mFragmentSwitch!!.setChecked(!mFragmentSwitch!!.isChecked)
        requireContext().stopService(Intent(context, FragmentWatchingService::class.java))
        requireContext().startService(Intent(context, FragmentWatchingService::class.java))
    }

    override fun onCheckedChanged(buttonView: CompoundButton, isChecked: Boolean) {
        val id = buttonView.id
        if (id == R.id.current_activity_switch) {
            mFragmentParent!!.visibility = if (isChecked) View.VISIBLE else View.GONE
            mFragmentSwitch!!.setChecked(
                sharedPreferences!!.getBoolean(
                    "current_fragment_show",
                    false
                )
            )
            mFragmentTimeParent!!.visibility = if (isChecked) View.VISIBLE else View.GONE
            mActivityTextsizeParent!!.visibility = if (isChecked) View.VISIBLE else View.GONE
            mMoveParent!!.visibility = if (isChecked) View.VISIBLE else View.GONE
        } else if (id == R.id.current_fragment_switch) {
            sharedPreferences!!.edit { putBoolean("current_fragment_show", isChecked) }
        }
    }

    companion object {
        private const val IS_REMOVE_ACCESSIBILITY_FOR_GOOGLE = true
    }
}
