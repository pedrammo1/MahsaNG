package com.v2ray.ang.ui

import android.os.Bundle
import android.view.View
import androidx.lifecycle.lifecycleScope
import com.v2ray.ang.BuildConfig
import com.v2ray.ang.R
import com.v2ray.ang.databinding.ActivityCoreUpdateBinding
import com.v2ray.ang.extension.toast
import com.v2ray.ang.util.CoreUpdateManager
import com.v2ray.ang.util.ReleaseInfo
import com.v2ray.ang.util.SpeedtestUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CoreUpdateActivity : BaseActivity() {
    private lateinit var binding: ActivityCoreUpdateBinding
    private var latestRelease: ReleaseInfo? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCoreUpdateBinding.inflate(layoutInflater)
        setContentView(binding.root)
        title = getString(R.string.title_core_update)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        binding.tvCurrentApp.text = getString(
            R.string.core_update_app_version,
            BuildConfig.VERSION_NAME,
            CoreUpdateManager.primaryAbi()
        )
        binding.tvCurrentCore.text = SpeedtestUtil.getLibVersion()

        binding.swAutoUpdate.isChecked = CoreUpdateManager.isAutoCheckEnabled()
        binding.swAutoUpdate.setOnCheckedChangeListener { _, isChecked ->
            CoreUpdateManager.setAutoCheckEnabled(isChecked)
        }

        binding.btnCheckUpdate.setOnClickListener { checkUpdates() }
        binding.btnInstallUpdate.setOnClickListener { downloadAndInstall() }
        binding.btnUpdateGeo.setOnClickListener { updateGeo() }

        checkUpdates()
    }

    private fun checkUpdates() {
        binding.btnCheckUpdate.isEnabled = false
        binding.btnInstallUpdate.visibility = View.GONE
        binding.tvUpdateStatus.text = getString(R.string.core_update_checking)
        binding.progressUpdate.visibility = View.VISIBLE
        binding.progressUpdate.isIndeterminate = true

        lifecycleScope.launch {
            val info = withContext(Dispatchers.IO) {
                CoreUpdateManager.checkLatestRelease(this@CoreUpdateActivity)
            }
            binding.progressUpdate.visibility = View.GONE
            binding.btnCheckUpdate.isEnabled = true

            if (info == null) {
                binding.tvUpdateStatus.text = getString(R.string.core_update_check_failed)
                return@launch
            }

            latestRelease = info
            if (info.isNewer) {
                binding.tvUpdateStatus.text = getString(R.string.core_update_found, info.tagName)
                if (info.changelog.isNotBlank()) {
                    binding.tvReleaseNotes.visibility = View.VISIBLE
                    binding.tvReleaseNotes.text = info.changelog
                }
                binding.btnInstallUpdate.visibility = if (info.apkUrl != null) View.VISIBLE else View.GONE
                if (info.apkUrl == null) {
                    toast(R.string.core_update_no_apk)
                }
            } else {
                binding.tvUpdateStatus.text = getString(R.string.core_update_up_to_date, info.tagName)
                binding.tvReleaseNotes.visibility = View.GONE
            }
        }
    }

    private fun downloadAndInstall() {
        val url = latestRelease?.apkUrl ?: run {
            toast(R.string.core_update_no_apk)
            return
        }
        binding.btnCheckUpdate.isEnabled = false
        binding.btnInstallUpdate.isEnabled = false
        binding.progressUpdate.visibility = View.VISIBLE
        binding.progressUpdate.isIndeterminate = false
        binding.progressUpdate.progress = 0

        lifecycleScope.launch {
            try {
                val apkFile = withContext(Dispatchers.IO) {
                    CoreUpdateManager.downloadApk(this@CoreUpdateActivity, url) { pct ->
                        runOnUiThread {
                            binding.progressUpdate.progress = pct
                            binding.tvUpdateStatus.text = getString(R.string.core_update_downloading, pct)
                        }
                    }
                }
                binding.progressUpdate.visibility = View.GONE
                binding.tvUpdateStatus.text = getString(R.string.core_update_ready_install)
                CoreUpdateManager.installApk(this@CoreUpdateActivity, apkFile)
            } catch (e: Exception) {
                binding.progressUpdate.visibility = View.GONE
                binding.tvUpdateStatus.text = getString(R.string.core_update_download_failed, e.message ?: "error")
            } finally {
                binding.btnCheckUpdate.isEnabled = true
                binding.btnInstallUpdate.isEnabled = true
            }
        }
    }

    private fun updateGeo() {
        binding.btnUpdateGeo.isEnabled = false
        binding.tvGeoStatus.visibility = View.VISIBLE
        binding.tvGeoStatus.text = getString(R.string.msg_downloading_content)

        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                CoreUpdateManager.updateGeoAssets(this@CoreUpdateActivity)
            }
            binding.btnUpdateGeo.isEnabled = true
            binding.tvGeoStatus.text = getString(
                if (ok) R.string.core_update_geo_success else R.string.core_update_geo_failed
            )
            toast(if (ok) R.string.core_update_geo_success else R.string.core_update_geo_failed)
        }
    }
}
