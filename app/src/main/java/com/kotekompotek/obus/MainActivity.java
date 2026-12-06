package com.kotekompotek.obus;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import java.io.File;

import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {
    private TextView authText;
    private TextView updateText;
    private TextView logText;
    private TextView shizukuText;
    private TextView vpnText;
    private EditText phoneInput;
    private EditText passwordInput;
    private Button loginBtn;
    private Button updateBtn;
    private boolean proxyRunning = false;
    private boolean vpnRunning = false;
    private UpdateManager.UpdateInfo pendingUpdate;
    private static final int REQUEST_VPN = 1002;
    private static final int REQUEST_SHIZUKU = 1001;

    private final Shizuku.OnRequestPermissionResultListener permissionResultListener =
        this::onRequestPermissionResult;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        TextView title = new TextView(this);
        title.setText("OBus");
        title.setTextSize(24);
        title.setPadding(32, 32, 32, 16);

        authText = new TextView(this);
        authText.setTextSize(14);
        authText.setPadding(32, 8, 32, 8);

        phoneInput = new EditText(this);
        phoneInput.setHint("Телефон ONAY, например +77001234567");
        phoneInput.setInputType(InputType.TYPE_CLASS_PHONE);
        phoneInput.setPadding(32, 8, 32, 8);

        passwordInput = new EditText(this);
        passwordInput.setHint("Пароль ONAY");
        passwordInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passwordInput.setPadding(32, 8, 32, 8);

        loginBtn = new Button(this);
        loginBtn.setText("Войти в ONAY и получить токен");
        loginBtn.setPadding(32, 8, 32, 8);
        loginBtn.setOnClickListener(v -> login());

        Button logoutBtn = new Button(this);
        logoutBtn.setText("Выйти из ONAY");
        logoutBtn.setPadding(32, 8, 32, 8);
        logoutBtn.setOnClickListener(v -> {
            new AuthStore(this).clear();
            updateAuthStatus();
            Toast.makeText(this, "Локальные данные входа удалены", Toast.LENGTH_SHORT).show();
        });

        updateText = new TextView(this);
        updateText.setTextSize(13);
        updateText.setPadding(32, 8, 32, 8);
        updateText.setText("Версия: " + new UpdateManager(this).currentVersionLabel());

        updateBtn = new Button(this);
        updateBtn.setText("Проверить обновление");
        updateBtn.setPadding(32, 8, 32, 8);
        updateBtn.setOnClickListener(v -> checkOrInstallUpdate());

        shizukuText = new TextView(this);
        shizukuText.setTextSize(14);
        shizukuText.setPadding(32, 8, 32, 8);

        vpnText = new TextView(this);
        vpnText.setTextSize(14);
        vpnText.setPadding(32, 8, 32, 8);
        vpnText.setText("VPN: Stopped");
        vpnText.setTextColor(0xFFCC0000);

        Button shizukuBtn = new Button(this);
        shizukuBtn.setText("Request Shizuku Permission");
        shizukuBtn.setPadding(32, 8, 32, 8);
        shizukuBtn.setOnClickListener(v -> requestShizukuPermission());

        Button proxyBtn = new Button(this);
        proxyBtn.setText("Start ONAY Proxy");
        proxyBtn.setPadding(32, 8, 32, 8);
        proxyBtn.setOnClickListener(v -> toggleProxy(proxyBtn));

        Button certBtn = new Button(this);
        certBtn.setText("Export CA Certificate");
        certBtn.setPadding(32, 8, 32, 8);
        certBtn.setOnClickListener(v -> exportCaCert());

        Button installCertBtn = new Button(this);
        installCertBtn.setText("Install CA Certificate (open file)");
        installCertBtn.setPadding(32, 8, 32, 8);
        installCertBtn.setOnClickListener(v -> openCertFile());

        Button vpnBtn = new Button(this);
        vpnBtn.setText("Start VPN Interceptor");
        vpnBtn.setPadding(32, 8, 32, 16);
        vpnBtn.setOnClickListener(v -> toggleVpn(vpnBtn));

        logText = new TextView(this);
        logText.setTextSize(12);
        logText.setPadding(32, 16, 32, 16);
        logText.setText("Log: Download/obus_log.txt");

        android.widget.LinearLayout layout = new android.widget.LinearLayout(this);
        layout.setOrientation(android.widget.LinearLayout.VERTICAL);
        layout.addView(title);
        layout.addView(authText);
        layout.addView(phoneInput);
        layout.addView(passwordInput);
        layout.addView(loginBtn);
        layout.addView(logoutBtn);
        layout.addView(updateText);
        layout.addView(updateBtn);
        layout.addView(shizukuText);
        layout.addView(shizukuBtn);
        layout.addView(vpnText);
        layout.addView(vpnBtn);
        layout.addView(certBtn);
        layout.addView(installCertBtn);
        layout.addView(proxyBtn);
        layout.addView(logText);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(layout);
        setContentView(scroll);

        startForegroundService(new Intent(this, ProxyService.class));
        proxyRunning = true;
        proxyBtn.setText("Stop ONAY Proxy");

        Shizuku.addRequestPermissionResultListener(permissionResultListener);
        updateShizukuStatus();
        updateAuthStatus();
        preloadOnaySecrets();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateShizukuStatus();
        updateAuthStatus();
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeRequestPermissionResultListener(permissionResultListener);
        super.onDestroy();
    }

    private void preloadOnaySecrets() {
        new Thread(() -> {
            OnaySecrets.Secrets secrets = OnaySecrets.load(this, null);
            runOnUiThread(() -> {
                if (!secrets.hasApplicationToken()) {
                    authText.setText("ONAY: " + (secrets.error != null ? secrets.error : "application token не получен"));
                    authText.setTextColor(0xFFCC0000);
                } else {
                    updateAuthStatus();
                }
            });
        }, "obus-secret-extract").start();
    }

    private void updateAuthStatus() {
        AuthStore store = new AuthStore(this);
        if (store.isSignedIn()) {
            authText.setText("ONAY: вход выполнен, токен сохранён локально");
            authText.setTextColor(0xFF00AA00);
            phoneInput.setText(store.getPhone());
        } else if (OnaySecrets.isOnayInstalled(this)) {
            authText.setText("ONAY: требуется вход для получения токена");
            authText.setTextColor(0xFFFF8800);
        } else {
            authText.setText("ONAY: официальное приложение kz.onay не установлено");
            authText.setTextColor(0xFFCC0000);
        }
    }

    private void login() {
        String phone = phoneInput.getText().toString().trim();
        String password = passwordInput.getText().toString();
        if (phone.isEmpty() || password.isEmpty()) {
            Toast.makeText(this, "Введите телефон и пароль ONAY", Toast.LENGTH_LONG).show();
            return;
        }
        loginBtn.setEnabled(false);
        loginBtn.setText("Вход...");
        new Thread(() -> {
            OnayAuthClient.LoginResult result = new OnayAuthClient(this, null).signIn(phone, password);
            runOnUiThread(() -> {
                loginBtn.setEnabled(true);
                loginBtn.setText("Войти в ONAY и получить токен");
                Toast.makeText(this, result.message, Toast.LENGTH_LONG).show();
                if (result.needsVerification && result.verificationHash != null) {
                    showSmsVerificationDialog(phone, password, result.verificationHash);
                }
                updateAuthStatus();
            });
        }, "obus-login").start();
    }

    private void showSmsVerificationDialog(String phone, String password, String hash) {
        EditText input = new EditText(this);
        input.setHint("SMS-код");
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        input.setPadding(pad, pad, pad, pad);
        new AlertDialog.Builder(this)
                .setTitle("Подтверждение нового устройства")
                .setMessage("ONAY отправил SMS-код. Он нужен один раз для регистрации OBus как доверенного устройства.")
                .setView(input)
                .setPositiveButton("Подтвердить", (dialog, which) -> {
                    String code = input.getText().toString().trim();
                    if (code.isEmpty()) return;
                    new Thread(() -> {
                        OnayAuthClient.LoginResult confirmResult =
                                new OnayAuthClient(this, null).confirmSmsAndSignIn(phone, password, hash, code);
                        runOnUiThread(() -> {
                            Toast.makeText(this, confirmResult.message, Toast.LENGTH_LONG).show();
                            updateAuthStatus();
                        });
                    }, "obus-confirm").start();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void checkOrInstallUpdate() {
        final UpdateManager manager = new UpdateManager(this);
        if (pendingUpdate != null && pendingUpdate.available) {
            updateBtn.setEnabled(false);
            manager.downloadAndInstall(pendingUpdate, (info, error) -> runOnUiThread(() -> {
                updateBtn.setEnabled(true);
                if (error != null) {
                    updateText.setText("Ошибка обновления: " + error);
                } else {
                    updateText.setText("Обновление загружено, запущен установщик");
                }
            }));
            return;
        }

        updateBtn.setEnabled(false);
        updateText.setText("Проверка обновлений...");
        manager.checkAsync((info, error) -> runOnUiThread(() -> {
            updateBtn.setEnabled(true);
            if (error != null) {
                updateText.setText("Ошибка проверки: " + error);
                updateBtn.setText("Проверить обновление");
                return;
            }
            pendingUpdate = info;
            if (info != null && info.available) {
                updateText.setText("Доступна версия " + info.versionName + " (" + info.versionCode + ")");
                updateBtn.setText("Скачать и установить");
            } else {
                updateText.setText("Обновлений нет. Текущая: " + manager.currentVersionLabel());
                updateBtn.setText("Проверить обновление");
            }
        }));
    }

    private void toggleProxy(Button btn) {
        if (proxyRunning) {
            stopService(new Intent(this, ProxyService.class));
            proxyRunning = false;
            btn.setText("Start ONAY Proxy");
        } else {
            startForegroundService(new Intent(this, ProxyService.class));
            proxyRunning = true;
            btn.setText("Stop ONAY Proxy");
        }
    }

    private void toggleVpn(Button btn) {
        if (vpnRunning) {
            Intent stopIntent = new Intent(this, CaptureVpnService.class);
            stopIntent.setAction("STOP");
            startService(stopIntent);
            vpnRunning = false;
            btn.setText("Start VPN Interceptor");
            vpnText.setText("VPN: Stopped");
            vpnText.setTextColor(0xFFCC0000);
        } else {
            Intent vpnIntent = VpnService.prepare(this);
            if (vpnIntent != null) {
                startActivityForResult(vpnIntent, REQUEST_VPN);
            } else {
                startVpnService();
            }
        }
    }

    private void startVpnService() {
        startForegroundService(new Intent(this, CaptureVpnService.class));
        vpnRunning = true;
        vpnText.setText("VPN: Running (intercepting 2GIS)");
        vpnText.setTextColor(0xFF00AA00);
        Toast.makeText(this, "VPN started. Install CA cert for SSL interception.",
            Toast.LENGTH_LONG).show();
    }

    private File getCaFile() {
        return new File(getExternalFilesDir(null), "OBus_CA.crt");
    }

    private void exportCaCert() {
        try {
            java.security.cert.X509Certificate caCert = CertManager.getInstance().getCaCert();

            File certFile = getCaFile();
            java.io.FileWriter fw = new java.io.FileWriter(certFile);
            fw.write("-----BEGIN CERTIFICATE-----\n");
            fw.write(android.util.Base64.encodeToString(
                caCert.getEncoded(), android.util.Base64.DEFAULT));
            fw.write("-----END CERTIFICATE-----\n");
            fw.close();

            Toast.makeText(this, "CA exported to:\n" + certFile.getAbsolutePath(),
                Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Export failed: " + e.getMessage(),
                Toast.LENGTH_LONG).show();
        }
    }

    private void openCertFile() {
        try {
            File certFile = getCaFile();
            if (!certFile.exists()) {
                exportCaCert();
                certFile = getCaFile();
            }

            Uri uri;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                uri = FileProvider.getUriForFile(this,
                    getPackageName() + ".fileprovider", certFile);
            } else {
                uri = Uri.fromFile(certFile);
            }

            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/x-x509-ca-cert");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Cannot open file: " + e.getMessage(),
                Toast.LENGTH_LONG).show();
        }
    }

    private void showCertInstructions() {
        new AlertDialog.Builder(this)
            .setTitle("Install CA Certificate")
            .setMessage(
                "1. Tap 'Export CA Certificate'\n\n" +
                "2. Open file manager (Проводник)\n\n" +
                "3. Navigate to: Android/data/com.kotekompotek.obus/files/\n\n" +
                "4. Tap OBus_CA.crt\n\n" +
                "5. Select 'CA certificate' when prompted\n\n" +
                "Or use: Settings > Security > Credentials > Install certificate > CA"
            )
            .setPositiveButton("OK", null)
            .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_VPN) {
            if (resultCode == RESULT_OK) {
                startVpnService();
            } else {
                Toast.makeText(this, "VPN permission denied",
                    Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void updateShizukuStatus() {
        try {
            if (!Shizuku.isPreV11()) {
                if (Shizuku.pingBinder()) {
                    if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                        shizukuText.setText("Shizuku: CONNECTED (granted)");
                        shizukuText.setTextColor(0xFF00AA00);
                    } else {
                        shizukuText.setText("Shizuku: CONNECTED (need permission)");
                        shizukuText.setTextColor(0xFFFF8800);
                    }
                } else {
                    shizukuText.setText("Shizuku: NOT RUNNING (start Shizuku)");
                    shizukuText.setTextColor(0xFFCC0000);
                }
            } else {
                shizukuText.setText("Shizuku: NOT INSTALLED");
                shizukuText.setTextColor(0xFFCC0000);
            }
        } catch (Exception e) {
            shizukuText.setText("Shizuku: error - " + e.getMessage());
            shizukuText.setTextColor(0xFFCC0000);
        }
    }

    private void requestShizukuPermission() {
        try {
            if (Shizuku.isPreV11()) {
                Toast.makeText(this, "Shizuku not installed", Toast.LENGTH_LONG).show();
                return;
            }
            if (!Shizuku.pingBinder()) {
                Toast.makeText(this, "Start Shizuku app first", Toast.LENGTH_LONG).show();
                return;
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Permission already granted", Toast.LENGTH_SHORT).show();
                updateShizukuStatus();
            } else {
                Shizuku.requestPermission(REQUEST_SHIZUKU);
            }
        } catch (Exception e) {
            Toast.makeText(this, "Shizuku error: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void onRequestPermissionResult(int requestCode, int grantResult) {
        if (requestCode == REQUEST_SHIZUKU) {
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "Shizuku permission granted!", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "Shizuku permission denied", Toast.LENGTH_LONG).show();
            }
            updateShizukuStatus();
        }
    }
}
