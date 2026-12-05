package com.skydodge.game;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public final class InAppUpdater {

    // Update this URL for each release channel. Host version.json as a public HTTPS file.
    // Recommended options (no login required for public repos/releases):
    // 1) GitHub raw file: https://raw.githubusercontent.com/<owner>/<repo>/main/version.json
    // 2) GitHub Release asset: https://github.com/<owner>/<repo>/releases/latest/download/version.json
    public static final String VERSION_JSON_URL =
            "https://raw.githubusercontent.com/mzohaib8182r-rgb/Sky-Dodge/main/version.json";

    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 8000;
    private static final String DOWNLOAD_FILE_NAME = "SkyDodge-update.apk";

    private final Activity activity;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private boolean checking;
    private boolean dialogShowing;
    private long downloadId = -1L;
    private BroadcastReceiver downloadReceiver;
    private AlertDialog progressDialog;
    private String pendingApkUrl;
    private String pendingVersionName;

    public InAppUpdater(Activity activity) {
        this.activity = activity;
    }

    public void checkForUpdates() {
        if (checking || dialogShowing || activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        if (!isNetworkAvailable()) {
            return;
        }
        checking = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final UpdateInfo info = fetchUpdateInfo();
                    if (info == null) {
                        return;
                    }
                    final int installedVersionCode = getInstalledVersionCode();
                    if (info.versionCode <= installedVersionCode) {
                        return;
                    }
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            showUpdateDialog(info);
                        }
                    });
                } catch (Exception ignored) {
                    // Network/parse errors must not crash or block normal play.
                } finally {
                    checking = false;
                }
            }
        }, "sky-dodge-update-check").start();
    }

    public void onResume() {
        if (pendingApkUrl != null && downloadReceiver == null && canInstallPackages()) {
            final String url = pendingApkUrl;
            final String versionName = pendingVersionName;
            pendingApkUrl = null;
            pendingVersionName = null;
            enqueueDownload(url, versionName);
        }
    }

    public void onDestroy() {
        unregisterDownloadReceiver();
        dismissProgressDialog();
    }

    private UpdateInfo fetchUpdateInfo() throws Exception {
        if (VERSION_JSON_URL == null || VERSION_JSON_URL.trim().isEmpty()) {
            return null;
        }
        if (!VERSION_JSON_URL.toLowerCase().startsWith("https://")) {
            return null;
        }
        HttpURLConnection connection = null;
        InputStream inputStream = null;
        try {
            URL url = new URL(VERSION_JSON_URL);
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestMethod("GET");
            connection.setUseCaches(false);
            connection.setRequestProperty("Accept", "application/json");
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) {
                return null;
            }
            inputStream = connection.getInputStream();
            String body = readAll(inputStream);
            if (body == null) {
                return null;
            }
            JSONObject json = new JSONObject(body.trim());
            if (!json.has("versionCode") || !json.has("apkUrl")) {
                return null;
            }
            int versionCode = json.getInt("versionCode");
            String apkUrl = json.optString("apkUrl", "").trim();
            if (versionCode <= 0 || apkUrl.isEmpty()) {
                return null;
            }
            if (!apkUrl.toLowerCase().startsWith("https://")) {
                return null;
            }
            UpdateInfo info = new UpdateInfo();
            info.versionCode = versionCode;
            info.versionName = json.optString("versionName", "").trim();
            info.apkUrl = apkUrl;
            info.forceUpdate = json.optBoolean("forceUpdate", false);
            info.releaseNotes = json.optString("releaseNotes", "").trim();
            return info;
        } finally {
            if (inputStream != null) {
                try {
                    inputStream.close();
                } catch (Exception ignored) {
                }
            }
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private String readAll(InputStream inputStream) throws Exception {
        BufferedReader reader = new BufferedReader(new InputStreamReader(inputStream, StandardCharsets.UTF_8));
        StringBuilder builder = new StringBuilder();
        String line;
        int total = 0;
        while ((line = reader.readLine()) != null) {
            total += line.length();
            if (total > 64 * 1024) {
                return null;
            }
            builder.append(line);
        }
        return builder.toString();
    }

    private int getInstalledVersionCode() {
        try {
            PackageManager pm = activity.getPackageManager();
            PackageInfo info = pm.getPackageInfo(activity.getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return (int) info.getLongVersionCode();
            }
            return info.versionCode;
        } catch (Exception ignored) {
            return 0;
        }
    }

    private void showUpdateDialog(final UpdateInfo info) {
        if (activity.isFinishing() || activity.isDestroyed() || dialogShowing) {
            return;
        }
        dialogShowing = true;
        String versionLabel = info.versionName == null || info.versionName.isEmpty()
                ? String.valueOf(info.versionCode)
                : info.versionName + " (" + info.versionCode + ")";
        StringBuilder message = new StringBuilder();
        message.append("A new version of Sky Dodge is available.\n\n");
        message.append("Version: ").append(versionLabel);
        if (info.releaseNotes != null && !info.releaseNotes.isEmpty()) {
            message.append("\n\nWhat's new:\n").append(info.releaseNotes);
        }
        if (info.forceUpdate) {
            message.append("\n\nThis update is required to continue.");
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle("Update Available");
        builder.setMessage(message.toString());
        builder.setCancelable(!info.forceUpdate);
        builder.setPositiveButton("Update", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                dialogShowing = false;
                startDownload(info);
            }
        });
        if (!info.forceUpdate) {
            builder.setNegativeButton("Later", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    dialogShowing = false;
                    dialog.dismiss();
                }
            });
        } else {
            builder.setNegativeButton("Exit", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    dialogShowing = false;
                    activity.finish();
                }
            });
        }
        builder.setOnCancelListener(new DialogInterface.OnCancelListener() {
            @Override
            public void onCancel(DialogInterface dialog) {
                dialogShowing = false;
            }
        });
        try {
            builder.show();
        } catch (Exception ignored) {
            dialogShowing = false;
        }
    }

    private void startDownload(UpdateInfo info) {
        pendingApkUrl = info.apkUrl;
        pendingVersionName = info.versionName;
        if (!canInstallPackages()) {
            showInstallPermissionDialog();
            return;
        }
        enqueueDownload(info.apkUrl, info.versionName);
    }

    private boolean canInstallPackages() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                return activity.getPackageManager().canRequestPackageInstalls();
            } catch (Exception ignored) {
                return false;
            }
        }
        return true;
    }

    private void showInstallPermissionDialog() {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(activity);
        builder.setTitle("Allow Install");
        builder.setMessage("To install the update, allow Sky Dodge to install unknown apps, then tap Update again.");
        builder.setCancelable(true);
        builder.setPositiveButton("Open Settings", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                openUnknownAppSettings();
            }
        });
        builder.setNegativeButton("Cancel", new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                dialog.dismiss();
            }
        });
        try {
            builder.show();
        } catch (Exception ignored) {
        }
    }

    private void openUnknownAppSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + activity.getPackageName()));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                activity.startActivity(intent);
                return;
            } catch (Exception ignored) {
            }
        }
        try {
            Intent intent = new Intent(Settings.ACTION_SECURITY_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (Exception ignored) {
            Toast.makeText(activity, "Unable to open install settings.", Toast.LENGTH_SHORT).show();
        }
    }

    private void enqueueDownload(String apkUrl, String versionName) {
        if (apkUrl == null || apkUrl.isEmpty()) {
            Toast.makeText(activity, "Update link is missing.", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!isNetworkAvailable()) {
            Toast.makeText(activity, "No internet connection.", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            File dir = activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (dir == null) {
                dir = new File(activity.getCacheDir(), "updates");
                if (!dir.exists() && !dir.mkdirs()) {
                    Toast.makeText(activity, "Unable to create download folder.", Toast.LENGTH_SHORT).show();
                    return;
                }
            }
            File outFile = new File(dir, DOWNLOAD_FILE_NAME);
            if (outFile.exists()) {
                // Best effort cleanup of previous download.
                //noinspection ResultOfMethodCallIgnored
                outFile.delete();
            }

            DownloadManager dm = (DownloadManager) activity.getSystemService(Context.DOWNLOAD_SERVICE);
            if (dm == null) {
                Toast.makeText(activity, "Download manager unavailable.", Toast.LENGTH_SHORT).show();
                return;
            }

            DownloadManager.Request request = new DownloadManager.Request(Uri.parse(apkUrl));
            request.setMimeType("application/vnd.android.package-archive");
            request.setTitle("Sky Dodge update");
            request.setDescription(versionName == null || versionName.isEmpty()
                    ? "Downloading latest version" : "Downloading version " + versionName);
            request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
            if (activity.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) != null) {
                request.setDestinationInExternalFilesDir(activity, Environment.DIRECTORY_DOWNLOADS, DOWNLOAD_FILE_NAME);
            } else {
                request.setDestinationUri(Uri.fromFile(outFile));
            }
            request.setAllowedOverMetered(true);
            request.setAllowedOverRoaming(true);

            downloadId = dm.enqueue(request);
            registerDownloadReceiver(outFile);
            showProgressDialog();
        } catch (Exception e) {
            Toast.makeText(activity, "Unable to start download.", Toast.LENGTH_SHORT).show();
        }
    }

    private void showProgressDialog() {
        dismissProgressDialog();
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        try {
            AlertDialog.Builder builder = new AlertDialog.Builder(activity);
            builder.setTitle("Downloading Update");
            builder.setMessage("Downloading the new version. You can continue when the installer opens.");
            builder.setCancelable(false);
            progressDialog = builder.create();
            progressDialog.show();
        } catch (Exception ignored) {
        }
    }

    private void dismissProgressDialog() {
        if (progressDialog != null) {
            try {
                if (progressDialog.isShowing()) {
                    progressDialog.dismiss();
                }
            } catch (Exception ignored) {
            }
            progressDialog = null;
        }
    }

    private void registerDownloadReceiver(final File outFile) {
        unregisterDownloadReceiver();
        downloadReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (intent == null) {
                    return;
                }
                long id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L);
                if (id != downloadId) {
                    return;
                }
                dismissProgressDialog();
                unregisterDownloadReceiver();
                handleDownloadComplete(outFile);
            }
        };
        IntentFilter filter = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                activity.registerReceiver(downloadReceiver, filter, Context.RECEIVER_EXPORTED);
            } else {
                activity.registerReceiver(downloadReceiver, filter);
            }
        } catch (Exception ignored) {
            // If receiver registration fails, user can still install from Downloads/notification.
            unregisterDownloadReceiver();
        }
    }

    private void unregisterDownloadReceiver() {
        if (downloadReceiver != null) {
            try {
                activity.unregisterReceiver(downloadReceiver);
            } catch (Exception ignored) {
            }
            downloadReceiver = null;
        }
    }

    private void handleDownloadComplete(File outFile) {
        DownloadManager dm = (DownloadManager) activity.getSystemService(Context.DOWNLOAD_SERVICE);
        if (dm == null) {
            Toast.makeText(activity, "Download manager unavailable.", Toast.LENGTH_SHORT).show();
            return;
        }
        int status = -1;
        String localUri = null;
        Cursor cursor = null;
        try {
            DownloadManager.Query query = new DownloadManager.Query();
            query.setFilterById(downloadId);
            cursor = dm.query(query);
            if (cursor != null && cursor.moveToFirst()) {
                int statusIdx = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS);
                int localIdx = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI);
                if (statusIdx >= 0) {
                    status = cursor.getInt(statusIdx);
                }
                if (localIdx >= 0) {
                    localUri = cursor.getString(localIdx);
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) {
                try {
                    cursor.close();
                } catch (Exception ignored) {
                }
            }
        }

        if (status != DownloadManager.STATUS_SUCCESSFUL) {
            Toast.makeText(activity, "Update download failed. Please try again.", Toast.LENGTH_LONG).show();
            return;
        }

        File apkFile = outFile;
        if ((apkFile == null || !apkFile.exists()) && localUri != null) {
            try {
                Uri uri = Uri.parse(localUri);
                if ("file".equals(uri.getScheme()) && uri.getPath() != null) {
                    apkFile = new File(uri.getPath());
                }
            } catch (Exception ignored) {
            }
        }
        if (apkFile == null || !apkFile.exists()) {
            Toast.makeText(activity, "Downloaded APK not found.", Toast.LENGTH_LONG).show();
            return;
        }
        installApk(apkFile);
    }

    private void installApk(File apkFile) {
        if (!canInstallPackages()) {
            showInstallPermissionDialog();
            return;
        }
        try {
            Uri apkUri = FileProvider.getUriForFile(activity,
                    activity.getPackageName() + ".fileprovider", apkFile);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            intent.putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true);
            try {
                activity.startActivity(intent);
            } catch (ActivityNotFoundException e) {
                Intent installIntent = new Intent(Intent.ACTION_INSTALL_PACKAGE);
                installIntent.setData(apkUri);
                installIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                installIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                installIntent.putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true);
                installIntent.putExtra(Intent.EXTRA_RETURN_RESULT, false);
                activity.startActivity(installIntent);
            }
        } catch (Exception e) {
            Toast.makeText(activity, "Unable to open installer.", Toast.LENGTH_LONG).show();
        }
    }

    private boolean isNetworkAvailable() {
        try {
            ConnectivityManager cm = (ConnectivityManager) activity.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) {
                return false;
            }
            NetworkInfo active = cm.getActiveNetworkInfo();
            return active != null && active.isConnected();
        } catch (Exception ignored) {
            return false;
        }
    }

    private static final class UpdateInfo {
        int versionCode;
        String versionName;
        String apkUrl;
        boolean forceUpdate;
        String releaseNotes;
    }
}
