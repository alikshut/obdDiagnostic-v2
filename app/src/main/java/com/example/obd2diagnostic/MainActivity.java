package com.example.obd2diagnostic;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.AsyncTask;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;
import com.google.android.material.progressindicator.CircularProgressIndicator;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public class MainActivity extends AppCompatActivity {

    // UI элементы
    private Button btnConnect, btnDisconnect, btnTest;
    private TextView tvSpeedValue, tvRPMValue, tvTemperatureValue, tvEngineLoadValue, tvMapValue;
    private TextView tvLog, connectionStatusText;
    private ImageView connectionStatusIcon;
    private CircularProgressIndicator speedIndicator, rpmIndicator, tempIndicator, loadIndicator, mapIndicator;

    // Bluetooth переменные
    private BluetoothAdapter bluetoothAdapter;
    private BluetoothSocket bluetoothSocket;
    private OutputStream outputStream;
    private InputStream inputStream;
    private ConnectedThread connectedThread;
    private static final UUID MY_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    // OBD команды (Toyota Corolla 2006)
    private static final String[] OBD_COMMANDS = {
            "01 0D", // Скорость
            "01 0C", // Обороты двигателя
            "01 05", // Температура (это точно работает!)
            "01 04", // Нагрузка на двигатель
            "01 0B"  // Давление
    };
    private Handler handler = new Handler(Looper.getMainLooper());
    private boolean isConnected = false;
    private boolean isConnecting = false;
    private static final String TAG = "OBD2App";

    // Разрешения
    private static final int REQUEST_ENABLE_BT = 1;
    private static final int REQUEST_PERMISSIONS = 2;
    private String[] PERMISSIONS = {
            Manifest.permission.BLUETOOTH,
            Manifest.permission.BLUETOOTH_ADMIN,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.ACCESS_FINE_LOCATION
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        // Инициализация UI
        initUI();

        // Проверка разрешений
        checkPermissions();

        // Проверка Bluetooth
        checkBluetooth();
    }

    private void initUI() {
        btnConnect = findViewById(R.id.btnConnect);
        btnDisconnect = findViewById(R.id.btnDisconnect);
        btnTest = findViewById(R.id.btnTest);

        tvSpeedValue = findViewById(R.id.tvSpeedValue);
        tvRPMValue = findViewById(R.id.tvRPMValue);
        tvTemperatureValue = findViewById(R.id.tvTemperatureValue);
        tvEngineLoadValue = findViewById(R.id.tvEngineLoadValue);
        tvMapValue = findViewById(R.id.tvMapValue);

        tvLog = findViewById(R.id.tvLog);
        connectionStatusText = findViewById(R.id.connectionStatusText);
        connectionStatusIcon = findViewById(R.id.connectionStatusIcon);

        speedIndicator = findViewById(R.id.speedIndicator);
        rpmIndicator = findViewById(R.id.rpmIndicator);
        tempIndicator = findViewById(R.id.tempIndicator);
        loadIndicator = findViewById(R.id.loadIndicator);
        mapIndicator = findViewById(R.id.mapIndicator);

        // Настройка индикаторов
        speedIndicator.setMax(220);
        rpmIndicator.setMax(8000);
        tempIndicator.setMax(120);
        loadIndicator.setMax(100);
        mapIndicator.setMax(255);

        // Обработчики кнопок
        btnConnect.setOnClickListener(v -> connectToDevice());
        btnDisconnect.setOnClickListener(v -> disconnectDevice());
        btnTest.setOnClickListener(v -> testConnection());

        // Инициализация тестовых данных для демонстрации
        updateTestData();

        Button btnFindPIDs = findViewById(R.id.btnFindPIDs);
        btnFindPIDs.setOnClickListener(v -> findAllPIDs());
    }

    private void checkPermissions() {
        List<String> permissionsNeeded = new ArrayList<>();
        for (String permission : PERMISSIONS) {
            if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
                permissionsNeeded.add(permission);
            }
        }

        if (!permissionsNeeded.isEmpty()) {
            ActivityCompat.requestPermissions(this,
                    permissionsNeeded.toArray(new String[0]), REQUEST_PERMISSIONS);
        } else {
            // Если разрешения уже есть, проверяем Bluetooth
            checkBluetooth();
        }
    }
    private void checkBluetooth() {
        bluetoothAdapter = BluetoothAdapter.getDefaultAdapter();
        if (bluetoothAdapter == null) {
            showToast("Устройство не поддерживает Bluetooth");
            updateStatus("Bluetooth не поддерживается", false);
        } else if (!bluetoothAdapter.isEnabled()) {
            try {
                Intent enableBtIntent = new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE);
                startActivityForResult(enableBtIntent, REQUEST_ENABLE_BT);
            } catch (SecurityException e) {
                Log.e(TAG, "Нет разрешения для включения Bluetooth: " + e.getMessage());
                showToast("Нужно разрешение на доступ к Bluetooth");
            }
        }
    }

    private void connectToDevice() {
        if (isConnecting) return;

        new ConnectTask().execute();
    }

    private class ConnectTask extends AsyncTask<Void, Void, Boolean> {
        private String errorMessage = "";

        @Override
        protected void onPreExecute() {
            isConnecting = true;
            updateStatus("Поиск OBD2 устройств...", false);
            btnConnect.setEnabled(false);
            addLog("Начинаем подключение...");
        }

        @Override
        protected Boolean doInBackground(Void... voids) {
            try {
                // Получаем список сопряженных устройств
                Set<BluetoothDevice> pairedDevices = null;
                try {
                    if (ContextCompat.checkSelfPermission(MainActivity.this,
                            Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
                        pairedDevices = bluetoothAdapter.getBondedDevices();
                    } else {
                        errorMessage = "Нет разрешения на доступ к Bluetooth устройствам";
                        return false;
                    }
                } catch (SecurityException e) {
                    errorMessage = "Ошибка безопасности: " + e.getMessage();
                    return false;
                }

                if (pairedDevices == null) {
                    errorMessage = "Не удалось получить список устройств";
                    return false;
                }

                BluetoothDevice obdDevice = null;

// Ищем OBD2 адаптер
                for (BluetoothDevice device : pairedDevices) {
                    try {
                        String deviceName = "";
                        if (ContextCompat.checkSelfPermission(MainActivity.this,
                                Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
                            deviceName = device.getName();
                        }

                        if (deviceName != null &&
                                (deviceName.contains("OBD") ||
                                        deviceName.contains("ELM") ||
                                        deviceName.contains("Vgate") ||
                                        deviceName.contains("Bluetooth") && deviceName.contains("Adapter"))) {
                            obdDevice = device;
                            addLog("Найден OBD2 адаптер: " + deviceName);
                            break;
                        }
                    } catch (SecurityException e) {
                        continue; // Пропускаем устройство если нет разрешения
                    }
                }

                if (obdDevice == null) {
                    // Если не нашли в сопряженных, показываем диалог для выбора
                    errorMessage = "OBD2 адаптер не найден в списке сопряженных устройств";
                    return false;
                }

                // Создаем сокет
                try {
                    // Попробуем создать RFCOMM сокет (стандартный способ)
                    bluetoothSocket = obdDevice.createRfcommSocketToServiceRecord(MY_UUID);
                } catch (Exception e1) {
                    addLog("Ошибка при создании сокета, пробуем альтернативный метод...");
                    try {
                        // Альтернативный метод для некоторых устройств
                        Method m = obdDevice.getClass().getMethod("createRfcommSocket", int.class);
                        bluetoothSocket = (BluetoothSocket) m.invoke(obdDevice, 1);
                    } catch (Exception e2) {
                        errorMessage = "Не удалось создать Bluetooth соединение";
                        return false;
                    }
                }
                try {
                    if (ContextCompat.checkSelfPermission(MainActivity.this,
                            Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED) {
                        bluetoothAdapter.cancelDiscovery();
                    }
                } catch (SecurityException e) {
                    Log.w(TAG, "Нет разрешения для cancelDiscovery: " + e.getMessage());
                }
                // Подключаемся
                bluetoothAdapter.cancelDiscovery();
                try {
                    bluetoothAdapter.cancelDiscovery();
                } catch (SecurityException e) {
                    Log.w(TAG, "Нет разрешения для cancelDiscovery: " + e.getMessage());
                }// Важно отменить поиск перед подключением
                bluetoothSocket.connect();

                // Получаем потоки ввода/вывода
                outputStream = bluetoothSocket.getOutputStream();
                inputStream = bluetoothSocket.getInputStream();

                // Инициализация OBD2 (сбрасываем буфер)
                Thread.sleep(200);
                sendCommand("ATZ\r"); // Сброс
                Thread.sleep(500);
                sendCommand("ATE0\r"); // Выключить эхо
                Thread.sleep(200);
                sendCommand("ATL0\r"); // Отключить перевод строк
                Thread.sleep(200);

                // Пробуем разные протоколы
                String[] protocols = {"ATSP0\r", "ATSP1\r", "ATSP2\r", "ATSP3\r", "ATSP4\r", "ATSP5\r", "ATSP6\r"};
                boolean protocolSet = false;

                for (String protocol : protocols) {
                    try {
                        sendCommand(protocol);
                        Thread.sleep(200);
                        String response = readResponse();
                        if (response.contains("OK")) {
                            addLog("Протокол установлен: " + protocol);
                            protocolSet = true;
                            break;
                        }
                    } catch (Exception e) {
                        continue;
                    }
                }

                if (!protocolSet) {
                    sendCommand("ATSP0\r"); // Автоопределение протокола
                    Thread.sleep(500);
                }

                return true;

            } catch (Exception e) {
                errorMessage = e.getMessage();
                Log.e(TAG, "Ошибка подключения: " + e.getMessage());
                e.printStackTrace();
                return false;
            }
        }

        @Override
        protected void onPostExecute(Boolean success) {
            isConnecting = false;

            if (success) {
                isConnected = true;
                updateStatus("Подключено к OBD2", true);
                btnConnect.setEnabled(false);
                btnDisconnect.setEnabled(true);
                addLog("Успешно подключено к OBD2 адаптеру");

                // Запускаем поток чтения данных
                connectedThread = new ConnectedThread();
                connectedThread.start();

                // Начинаем опрос данных
                startDataPolling();

            } else {
                updateStatus("Ошибка подключения", false);
                btnConnect.setEnabled(true);
                showToast("Ошибка подключения: " + errorMessage);
                addLog("Ошибка: " + errorMessage);

                // Показываем диалог с инструкциями
                showConnectionHelpDialog();
            }
        }
    }

    private void sendCommand(String command) {
        try {
            if (outputStream != null) {
                outputStream.write(command.getBytes());
                outputStream.flush();
                addLog("Отправка: " + command.trim());
            }
        } catch (IOException e) {
            Log.e(TAG, "Ошибка отправки команды: " + e.getMessage());
        }
    }

    private String readResponse() {
        StringBuilder response = new StringBuilder();
        try {
            int bytesAvailable = inputStream.available();
            if (bytesAvailable > 0) {
                byte[] buffer = new byte[bytesAvailable];
                int bytesRead = inputStream.read(buffer);
                response.append(new String(buffer, 0, bytesRead));
            }
        } catch (IOException e) {
            Log.e(TAG, "Ошибка чтения ответа: " + e.getMessage());
        }
        return response.toString().trim();
    }

    private void disconnectDevice() {
        try {
            isConnected = false;

            if (connectedThread != null) {
                connectedThread.cancel();
                connectedThread = null;
            }

            if (outputStream != null) {
                outputStream.close();
            }

            if (inputStream != null) {
                inputStream.close();
            }

            if (bluetoothSocket != null) {
                bluetoothSocket.close();
            }

            updateStatus("Отключено", false);
            btnConnect.setEnabled(true);
            btnDisconnect.setEnabled(false);
            addLog("Устройство отключено");

            // Сброс значений
            resetValues();

        } catch (IOException e) {
            Log.e(TAG, "Ошибка при отключении: " + e.getMessage());
        }
    }

    private void startDataPolling() {
        Runnable dataPollingRunnable = new Runnable() {
            @Override
            public void run() {
                if (isConnected && connectedThread != null) {
                    String[] commands = {
                            "01 0D\r",  // Скорость
                            "01 0C\r",  // RPM
                            "01 05\r",  // Температура
                            "01 04\r",  // Нагрузка
                            "01 0B\r"   // MAP
                    };

                    for (String command : commands) {
                        connectedThread.write(command);
                        try {
                            Thread.sleep(200);
                        } catch (InterruptedException e) {
                            e.printStackTrace();
                        }
                    }
                }

                if (isConnected) {
                    handler.postDelayed(this, 2000); // Увеличь интервал до 2 секунд
                }
            }
        };
        handler.postDelayed(dataPollingRunnable, 2000);
    }

    private void testConnection() {
        if (!isConnected) {
            showToast("Сначала подключитесь к OBD2 адаптеру");
            return;
        }

        addLog("Запуск теста соединения...");

        new Thread(() -> {
            try {
                // ТЕСТ 1: Команда ATI (информация об адаптере)
                sendCommand("ATI\r");
                Thread.sleep(500);
                final String atiResponse = readResponse();
                runOnUiThread(() -> {
                    addLog("ATI: " + atiResponse);
                    if (atiResponse.contains("ELM") || atiResponse.contains("OBD")) {
                        showToast("Адаптер отвечает: " + atiResponse);
                    }
                });

                // ТЕСТ 2: Команда 0100 (проверка поддерживаемых PID)
                sendCommand("01 00\r");
                Thread.sleep(500);
                final String pidResponse = readResponse();
                runOnUiThread(() -> {
                    addLog("PID 0100: " + pidResponse);
                    if (pidResponse.contains("41") && pidResponse.contains("00")) {
                        showToast("Авто поддерживает OBD2 команды");
                    }
                });

                // ТЕСТ 3: Скорость
                sendCommand("01 0D\r");
                Thread.sleep(500);
                final String speedResponse = readResponse();
                runOnUiThread(() -> {
                    addLog("Скорость: " + speedResponse);
                    processOBDResponse(speedResponse);
                });

            } catch (Exception e) {
                final String error = e.getMessage();
                runOnUiThread(() -> {
                    addLog("Ошибка теста: " + error);
                    showToast("Ошибка тестирования");
                });
            }
        }).start();
    }

    private void updateStatus(String status, boolean connected) {
        runOnUiThread(() -> {
            connectionStatusText.setText(status);
            if (connected) {
                connectionStatusText.setTextColor(Color.GREEN);
                connectionStatusIcon.setColorFilter(Color.GREEN);
                connectionStatusIcon.setImageResource(android.R.drawable.presence_online);
            } else {
                connectionStatusText.setTextColor(Color.RED);
                connectionStatusIcon.setColorFilter(Color.RED);
                connectionStatusIcon.setImageResource(android.R.drawable.presence_offline);
            }
        });
    }

    private void addLog(String message) {
        runOnUiThread(() -> {
            String currentLog = tvLog.getText().toString();
            tvLog.setText("[" + System.currentTimeMillis() % 100000 + "] " + message + "\n" + currentLog);
        });
    }

    private void showToast(String message) {
        runOnUiThread(() -> Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show());
    }

    private void resetValues() {
        runOnUiThread(() -> {
            tvSpeedValue.setText("0");
            tvRPMValue.setText("0");
            tvTemperatureValue.setText("0");
            tvEngineLoadValue.setText("0");
            tvMapValue.setText("0");

            speedIndicator.setProgress(0);
            rpmIndicator.setProgress(0);
            tempIndicator.setProgress(0);
            loadIndicator.setProgress(0);
            mapIndicator.setProgress(0);
        });
    }

    private void updateTestData() {
        // Тестовые данные для демонстрации (когда нет реального подключения)
        runOnUiThread(() -> {
            tvSpeedValue.setText("65");
            tvRPMValue.setText("2450");
            tvTemperatureValue.setText("87");
            tvEngineLoadValue.setText("45");
            tvMapValue.setText("98");

            speedIndicator.setProgress(65);
            rpmIndicator.setProgress(2450);
            tempIndicator.setProgress(87);
            loadIndicator.setProgress(45);
            mapIndicator.setProgress(98);
        });
    }

    private void showConnectionHelpDialog() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Помощь по подключению");
        builder.setMessage("1. Убедитесь, что OBD2 адаптер включен и вставлен в разъем автомобиля\n" +
                "2. Заведите двигатель (не обязательно, но рекомендуется)\n" +
                "3. Сопрягите адаптер с телефоном через настройки Bluetooth\n" +
                "4. Имя адаптера обычно содержит 'OBD', 'ELM' или 'Vgate'\n" +
                "5. PIN-код обычно: 0000 или 1234\n\n" +
                "Для Toyota Corolla 2006 используется протокол ISO 9141-2 или KWP2000");
        builder.setPositiveButton("Понятно", null);
        builder.setNegativeButton("Повторить попытку", (dialog, which) -> connectToDevice());
        builder.show();
    }

    private class ConnectedThread extends Thread {
        private boolean running = true;

        public void run() {
            byte[] buffer = new byte[1024];
            int bytes;

            while (running) {
                try {
                    // Читаем данные из потока
                    if (inputStream != null && inputStream.available() > 0) {
                        bytes = inputStream.read(buffer);
                        String receivedData = new String(buffer, 0, bytes);
                        processOBDResponse(receivedData);
                    }
                    Thread.sleep(100);
                } catch (IOException | InterruptedException e) {
                    if (running) {
                        Log.e(TAG, "Ошибка чтения данных: " + e.getMessage());
                        runOnUiThread(() -> {
                            if (isConnected) {
                                showToast("Потеряно соединение");
                                disconnectDevice();
                            }
                        });
                        break;
                    }
                }
            }
        }

        public void write(String command) {
            try {
                if (outputStream != null) {
                    outputStream.write(command.getBytes());
                    outputStream.flush();
                }
            } catch (IOException e) {
                Log.e(TAG, "Ошибка отправки команды: " + e.getMessage());
            }
        }

        public void cancel() {
            running = false;
            interrupt();
        }
    }

    private void processOBDResponse(String response) {
        if (response == null || response.trim().isEmpty()) {
            addLog("Пустой ответ от адаптера");
            return;
        }

        // ВАЖНО: Сохраняем оригинальный ответ для лога
        String originalResponse = response;

        // Убираем символ > и пробелы, приводим к верхнему регистру
        response = response.toUpperCase()
                .replace(">", "")
                .replace(" ", "")
                .replace("SEARCHING...", "")
                .replace("NODATA", "")
                .trim();

        // Логируем для отладки
        addLog("Очищенный: " + response);

        if (response.length() < 4) {
            addLog("Слишком короткий: " + originalResponse);
            return;
        }

        try {
            // 1. ТЕМПЕРАТУРА (команда 0105) - ЭТО РАБОТАЕТ!
            if (response.contains("4105")) {
                int index = response.indexOf("4105") + 4;
                if (index + 2 <= response.length()) {
                    String hexTemp = response.substring(index, index + 2);
                    int temp = Integer.parseInt(hexTemp, 16) - 40;
                    addLog("Температура: " + temp + "°C (hex: " + hexTemp + ")");
                    updateTemperature(temp);
                    return; // Выходим после успешного парсинга
                }
            }

            // 2. СКОРОСТЬ (команда 010D)
            if (response.contains("410D")) {
                int index = response.indexOf("410D") + 4;
                if (index + 2 <= response.length()) {
                    String hexSpeed = response.substring(index, index + 2);
                    int speed = Integer.parseInt(hexSpeed, 16);
                    addLog("Скорость: " + speed + " км/ч (hex: " + hexSpeed + ")");
                    updateSpeed(speed);
                    return;
                }
            }

            // 3. ОБОРОТЫ (команда 010C) - ПРОВЕРЬТЕ ПОДДЕРЖКУ!
            if (response.contains("410C")) {
                int index = response.indexOf("410C") + 4;
                if (index + 4 <= response.length()) {
                    String hexRPM = response.substring(index, index + 4);
                    int rpm = Integer.parseInt(hexRPM, 16) / 4;
                    addLog("RPM: " + rpm + " об/мин (hex: " + hexRPM + ")");
                    updateRPM(rpm);
                    return;
                }
            }

            // 4. НАГРУЗКА (команда 0104)
            if (response.contains("4104")) {
                int index = response.indexOf("4104") + 4;
                if (index + 2 <= response.length()) {
                    String hexLoad = response.substring(index, index + 2);
                    int load = (int) (Integer.parseInt(hexLoad, 16) * 100.0 / 255.0);
                    addLog("Нагрузка: " + load + "% (hex: " + hexLoad + ")");
                    updateEngineLoad(load);
                    return;
                }
            }

            // 5. MAP (команда 010B) - ВАША ТОЙОТА МОЖЕТ НЕ ПОДДЕРЖИВАТЬ!
            if (response.contains("410B")) {
                int index = response.indexOf("410B") + 4;
                if (index + 2 <= response.length()) {
                    String hexMAP = response.substring(index, index + 2);
                    int map = Integer.parseInt(hexMAP, 16);
                    addLog("MAP: " + map + " кПа (hex: " + hexMAP + ")");
                    updateMAP(map);
                    return;
                }
            }

            // Обработка других ответов
            if (originalResponse.contains("NO DATA")) {
                addLog("Команда не поддерживается авто");
            } else if (originalResponse.contains("?")) {
                addLog("Неизвестная команда");
            } else if (response.length() > 0) {
                addLog("Не могу распарсить: " + originalResponse);
            }

        } catch (Exception e) {
            Log.e(TAG, "Ошибка парсинга: " + e.getMessage());
            addLog("Ошибка парсинга: " + originalResponse);
        }
    }

    private void updateSpeed(final int speed) {
        runOnUiThread(() -> {
            tvSpeedValue.setText(String.valueOf(speed));
            speedIndicator.setProgress(speed);
        });
    }

    private void updateRPM(final int rpm) {
        runOnUiThread(() -> {
            tvRPMValue.setText(String.valueOf(rpm));
            rpmIndicator.setProgress(Math.min(rpm, 8000));
        });
    }

    private void updateTemperature(final int temp) {
        runOnUiThread(() -> {
            tvTemperatureValue.setText(String.valueOf(temp));
            tempIndicator.setProgress(temp);

            // Изменение цвета при перегреве
            if (temp > 100) {
                tvTemperatureValue.setTextColor(Color.RED);
                tempIndicator.setIndicatorColor(Color.RED);
            } else if (temp > 90) {
                tvTemperatureValue.setTextColor(Color.YELLOW);
                tempIndicator.setIndicatorColor(Color.YELLOW);
            } else {
                tvTemperatureValue.setTextColor(Color.parseColor("#FF9800"));
                tempIndicator.setIndicatorColor(Color.parseColor("#FF9800"));
            }
        });
    }

    private void updateEngineLoad(final int load) {
        runOnUiThread(() -> {
            tvEngineLoadValue.setText(String.valueOf(load));
            loadIndicator.setProgress(load);

            // Изменение цвета при высокой нагрузке
            if (load > 80) {
                tvEngineLoadValue.setTextColor(Color.RED);
                loadIndicator.setIndicatorColor(Color.RED);
            } else if (load > 60) {
                tvEngineLoadValue.setTextColor(Color.YELLOW);
                loadIndicator.setIndicatorColor(Color.YELLOW);
            } else {
                tvEngineLoadValue.setTextColor(Color.parseColor("#9C27B0"));
                loadIndicator.setIndicatorColor(Color.parseColor("#9C27B0"));
            }
        });
    }

    private void updateMAP(final int map) {
        runOnUiThread(() -> {
            tvMapValue.setText(String.valueOf(map));
            mapIndicator.setProgress(Math.min(map, 255));
        });
    }

    private void findAllPIDs() {
        if (!isConnected) {
            showToast("Сначала подключитесь к адаптеру");
            return;
        }

        addLog("=== НАЧИНАЕМ ПОИСК ВСЕХ PID ===");
        addLog("Будет проверено 50 команд...");

        new Thread(() -> {
            try {
                // Проверяем PID с 00 до 49 (шестнадцатеричные: 00 до 31)
                for (int i = 0; i <= 0x31; i++) {
                    // Форматируем команду: "01 00", "01 01", ... "01 31"
                    String pidCommand = String.format("01 %02X", i);

                    // Отправляем команду
                    sendCommand(pidCommand + "\r");
                    Thread.sleep(300); // Ждём ответ

                    // Читаем ответ
                    final String response = readResponse();
                    final String currentCmd = pidCommand;

                    // Проверяем в UI потоке
                    runOnUiThread(() -> {
                        // Фильтруем пустые и ошибочные ответы
                        if (response != null &&
                                !response.trim().isEmpty() &&
                                !response.contains("NO DATA") &&
                                !response.contains("UNABLE") &&
                                !response.contains("?") &&
                                !response.contains("ERROR")) {

                            // Это рабочий PID!
                            addLog("✅ РАБОЧИЙ: " + currentCmd + " -> " + response);

                            // Особо отмечаем RPM и MAP
                            if (currentCmd.equals("01 0C")) {
                                addLog("🎯 ЭТО ОБОРОТЫ (RPM)! Ответ: " + response);
                            }
                            if (currentCmd.equals("01 0B")) {
                                addLog("🎯 ЭТО ДАВЛЕНИЕ (MAP)! Ответ: " + response);
                            }
                        } else {
                            // Не рабочий PID
                            addLog("❌ " + currentCmd + " -> NO DATA");
                        }
                    });
                }

                runOnUiThread(() -> {
                    showToast("Поиск завершен! Смотрите лог");
                    addLog("=== ПОИСК ЗАВЕРШЕН ===");
                });

            } catch (Exception e) {
                runOnUiThread(() -> {
                    addLog("Ошибка поиска PID: " + e.getMessage());
                    showToast("Ошибка поиска");
                });
            }
        }).start();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        disconnectDevice();
        if (handler != null) {
            handler.removeCallbacksAndMessages(null);
        }
    }
}