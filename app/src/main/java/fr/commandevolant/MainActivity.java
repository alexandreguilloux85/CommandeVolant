package fr.commandevolant;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.*;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import java.util.ArrayList;
import java.util.Comparator;

/** Prototype: the phone acts as a Bluetooth classic HID consumer control remote. */
public class MainActivity extends Activity {
    // Report 1: bit 0 = Volume Increment (0xE9), bit 1 = Volume Decrement (0xEA).
    // Six padding bits. No keyboard, pointer, or other commands are exposed.
    private static final byte[] DESCRIPTOR = {
        0x05,0x0C, 0x09,0x01, (byte)0xA1,0x01, (byte)0x85,0x01,
        0x15,0x00, 0x25,0x01, 0x09,(byte)0xE9, 0x09,(byte)0xEA,
        0x75,0x01, (byte)0x95,0x02, (byte)0x81,0x02,
        0x75,0x06, (byte)0x95,0x01, (byte)0x81,0x03, (byte)0xC0
    };
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ArrayList<BluetoothDevice> devices = new ArrayList<>();
    private BluetoothAdapter adapter;
    private BluetoothHidDevice hid;
    private BluetoothDevice host;
    private boolean registered, registering, requestingProfile, sending, connecting;
    private boolean destroyed;
    private static final long IDLE_MS = 20000, FIRST_REPEAT_MS = 400, REPEAT_MS = 180;
    private FrameLayout frame;
    private View blackout;
    private CheckBox idleEnabled;
    private boolean resumed, blanked, wakeGesture, touchActive;
    private float oldBrightness = -1f;
    private int oldSystemUi;
    private int heldBit;
    private Button heldButton;
    private final Runnable idleTask = this::enterIdle;
    private final Runnable repeatTask = new Runnable() {
        @Override public void run() {
            if (heldBit == 0 || !resumed || !hasWindowFocus() || blanked || !volumeReady()) {
                stopRepeat(); return;
            }
            if (!sending) send(heldBit);
            if (heldBit != 0) handler.postDelayed(this, REPEAT_MS);
        }
    };
    private TextView status;
    private Spinner selector;
    private Button up, down, connect;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(Color.rgb(20,23,28));
        getWindow().setNavigationBarColor(Color.rgb(20,23,28));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16),dp(10),dp(16),dp(10));
        root.setBackgroundColor(Color.rgb(20,23,28));
        TextView title = new TextView(this);
        title.setText("CommandeVolant"); title.setTextColor(Color.WHITE);
        title.setTextSize(25); title.setGravity(Gravity.CENTER); title.setTypeface(null, Typeface.BOLD);
        root.addView(title);
        status = new TextView(this); status.setGravity(Gravity.CENTER); status.setTextSize(16);
        status.setTextColor(0xFFB8C6D6); status.setPadding(0,dp(8),0,dp(8)); root.addView(status);
        up = volumeButton("+\nVOLUME",0xFF294663); down = volumeButton("−\nVOLUME",0xFF303A47);
        root.addView(up, weighted()); root.addView(down, weighted());
        bindVolume(up,1); bindVolume(down,2);
        selector = new Spinner(this); root.addView(selector, new LinearLayout.LayoutParams(-1,dp(48)));
        connect = new Button(this); connect.setText("Connecter / déconnecter"); root.addView(connect);
        connect.setOnClickListener(v -> connectSelected());
        LinearLayout settings = new LinearLayout(this);
        Button refresh = new Button(this); refresh.setText("Actualiser");
        Button pair = new Button(this); pair.setText("Bluetooth");
        settings.addView(refresh,new LinearLayout.LayoutParams(0,-2,1));
        settings.addView(pair,new LinearLayout.LayoutParams(0,-2,1)); root.addView(settings);
        refresh.setOnClickListener(v -> setup(true));
        pair.setOnClickListener(v -> {
            if (!allowed()) { setup(true); return; }
            if (adapter != null && adapter.isEnabled()) {
                try {
                    Intent discover = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);
                    discover.putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION,120);
                    startActivity(discover);
                    return;
                } catch (RuntimeException ignored) { }
            }
            startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
        });
        idleEnabled = new CheckBox(this);
        idleEnabled.setText("Veille noire après 20 s");
        idleEnabled.setTextColor(0xFFB8C6D6);
        idleEnabled.setChecked(getPreferences(MODE_PRIVATE).getBoolean("idleEnabled", true));
        root.addView(idleEnabled);
        idleEnabled.setOnCheckedChangeListener((button, checked) -> {
            getPreferences(MODE_PRIVATE).edit().putBoolean("idleEnabled",checked).apply();
            if (!checked) leaveIdle();
            armIdle();
        });
        frame = new FrameLayout(this);
        frame.addView(root, new FrameLayout.LayoutParams(-1,-1));
        blackout = new View(this);
        blackout.setBackgroundColor(Color.BLACK);
        blackout.setVisibility(View.GONE);
        frame.addView(blackout, new FrameLayout.LayoutParams(-1,-1));
        setContentView(frame);
        BluetoothManager manager = getSystemService(BluetoothManager.class);
        adapter = manager == null ? null : manager.getAdapter();
        setStatus("Initialisation Bluetooth…");
        buttons();
        setup(true);
    }
    private boolean volumeReady() {
        return registered && hid != null && host != null && !connecting && allowed();
    }
    private void bindVolume(Button button, int bit) {
        button.setOnClickListener(v -> { if (!blanked && !sending) send(bit); });
        button.setOnTouchListener((v, event) -> {
            switch(event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (!button.isEnabled() || blanked) return true;
                    stopRepeat();
                    heldBit = bit;
                    heldButton = button;
                    button.setPressed(true);
                    button.performClick();
                    if (heldBit != 0) handler.postDelayed(repeatTask,FIRST_REPEAT_MS);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (heldButton == button && (event.getX() < 0 || event.getY() < 0 ||
                            event.getX() >= button.getWidth() || event.getY() >= button.getHeight())) stopRepeat();
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_POINTER_UP:
                    stopRepeat();
                    return true;
                default: return true;
            }
        });
    }
    private void stopRepeat() {
        heldBit = 0;
        handler.removeCallbacks(repeatTask);
        if (heldButton != null) { heldButton.setPressed(false); heldButton = null; }
        if (connect != null) connect.setEnabled(registered && !connecting && !sending);
    }
    private void armIdle() {
        handler.removeCallbacks(idleTask);
        if (resumed && hasWindowFocus() && !blanked && !touchActive && heldBit == 0 &&
                idleEnabled != null && idleEnabled.isChecked() && volumeReady()) {
            handler.postDelayed(idleTask, IDLE_MS);
        }
    }
    private void enterIdle() {
        if (!resumed || !hasWindowFocus() || blanked || touchActive || heldBit != 0 ||
                !volumeReady() || !idleEnabled.isChecked()) return;
        blanked = true;
        WindowManager.LayoutParams params = getWindow().getAttributes();
        oldBrightness = params.screenBrightness;
        oldSystemUi = getWindow().getDecorView().getSystemUiVisibility();
        params.screenBrightness = 0.01f;
        getWindow().setAttributes(params);
        blackout.setVisibility(View.VISIBLE);
        getWindow().getDecorView().setSystemUiVisibility(oldSystemUi |
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }
    private void leaveIdle() {
        if (!blanked) return;
        blanked = false;
        WindowManager.LayoutParams params = getWindow().getAttributes();
        params.screenBrightness = oldBrightness;
        getWindow().setAttributes(params);
        getWindow().getDecorView().setSystemUiVisibility(oldSystemUi);
        blackout.setVisibility(View.GONE);
    }
    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            touchActive = true;
            handler.removeCallbacks(idleTask);
            wakeGesture = blanked;
            if (wakeGesture) leaveIdle();
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN) stopRepeat();
        boolean consumed = wakeGesture || super.dispatchTouchEvent(event);
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            stopRepeat();
            touchActive = false;
            wakeGesture = false;
            armIdle();
        }
        return consumed;
    }
    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus) {
            stopRepeat(); handler.removeCallbacks(idleTask);
            leaveIdle(); touchActive = false; wakeGesture = false;
        } else armIdle();
    }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private LinearLayout.LayoutParams weighted() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1,0,1); p.setMargins(0,dp(5),0,dp(5)); return p;
    }
    private Button volumeButton(String label,int color) {
        Button b = new Button(this); b.setText(label); b.setTextSize(36); b.setTextColor(Color.WHITE);
        b.setAllCaps(false); b.setTypeface(null,Typeface.BOLD); b.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable(); bg.setColor(color); bg.setCornerRadius(dp(18)); b.setBackground(bg);
        return b;
    }
    private void setStatus(String s) { status.setText(s); }
    private void buttons() {
        // Keep the touched view enabled during the short HID press/release cycle.
        boolean ready = volumeReady();
        if (!ready) { stopRepeat(); leaveIdle(); }
        up.setEnabled(ready); down.setEnabled(ready); up.setAlpha(ready?1f:0.45f); down.setAlpha(ready?1f:0.45f);
        connect.setEnabled(registered && !connecting && !sending && heldBit == 0);
        armIdle();
    }
    private boolean allowed() {
        return Build.VERSION.SDK_INT < 31 || (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED
            && checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE)==PackageManager.PERMISSION_GRANTED);
    }
    @Override protected void onResume() {
        super.onResume(); resumed = true;
        if (status != null) setup(false);
        armIdle();
    }
    @Override protected void onPause() {
        resumed = false;
        stopRepeat(); handler.removeCallbacks(idleTask);
        leaveIdle(); touchActive = false; wakeGesture = false;
        super.onPause();
    }
    @Override public void onRequestPermissionsResult(int code,String[] p,int[] grants) {
        super.onRequestPermissionsResult(code,p,grants); if (code==10) setup(false);
    }
    private void setup(boolean ask) {
        if (destroyed) return;
        if (adapter == null) { setStatus("Bluetooth indisponible sur ce téléphone"); return; }
        if (!allowed()) {
            setStatus("Autoriser les appareils à proximité");
            if (ask && Build.VERSION.SDK_INT >=31) requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.BLUETOOTH_ADVERTISE},10);
            return;
        }
        if (!adapter.isEnabled()) { setStatus("Active le Bluetooth puis Actualiser"); return; }
        refreshDevices();
        if (hid != null) { if (!registered && !registering) register(); return; }
        if (requestingProfile) return;
        requestingProfile = true;
        try {
            if (!adapter.getProfileProxy(this, listener, BluetoothProfile.HID_DEVICE)) {
                requestingProfile=false; setStatus("Profil HID non disponible");
            } else handler.postDelayed(() -> { if (requestingProfile && hid==null) { requestingProfile=false; setStatus("Profil HID sans réponse : Actualiser"); } },6000);
        } catch (RuntimeException e) { requestingProfile=false; setStatus("Profil HID inaccessible"); }
    }
    private void refreshDevices() {
        String previous = null;
        int old=selector.getSelectedItemPosition();
        if (old>=0 && old<devices.size()) previous=devices.get(old).getAddress();
        devices.clear(); devices.addAll(adapter.getBondedDevices());
        devices.sort(Comparator.comparing(d -> d.getName()==null?d.getAddress():d.getName(),String.CASE_INSENSITIVE_ORDER));
        ArrayList<String> labels=new ArrayList<>(); int selected=0;
        for (BluetoothDevice d:devices) {
            if (d.getAddress().equals(previous)) selected=labels.size();
            labels.add((d.getName()==null?"Appareil":d.getName())+" • "+d.getAddress());
        }
        if (labels.isEmpty()) labels.add("Aucun appareil associé");
        ArrayAdapter<String> rows=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,labels);
        rows.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        selector.setAdapter(rows); selector.setSelection(selected);
    }
    private final BluetoothProfile.ServiceListener listener=new BluetoothProfile.ServiceListener() {
        @Override public void onServiceConnected(int profile,BluetoothProfile proxy) {
            runOnUiThread(() -> {
                if (destroyed) { adapter.closeProfileProxy(profile,proxy); return; }
                requestingProfile=false; hid=(BluetoothHidDevice)proxy; register();
            });
        }
        @Override public void onServiceDisconnected(int profile) {
            runOnUiThread(() -> { hid=null; host=null; requestingProfile=false; registered=false; registering=false; connecting=false; sending=false; if (!destroyed) { setStatus("Service Bluetooth déconnecté"); buttons(); } });
        }
    };
    private void register() {
        if (hid==null || !allowed() || registered || registering) return;
        BluetoothHidDeviceAppSdpSettings sdp = new BluetoothHidDeviceAppSdpSettings("CommandeVolant","Volume + / −","CommandeVolant",BluetoothHidDevice.SUBCLASS2_REMOTE_CONTROL,DESCRIPTOR);
        registering=true;
        try {
            if (!hid.registerApp(sdp,null,null,getMainExecutor(),callback)) { registering=false; setStatus("Enregistrement HID refusé"); }
            else { setStatus("Activation de la télécommande…"); handler.postDelayed(() -> { if (registering) { registering=false; setStatus("HID sans réponse : Actualiser"); } },6000); }
        } catch (RuntimeException e) { registering=false; setStatus("HID non autorisé par le téléphone"); }
        buttons();
    }
    private final BluetoothHidDevice.Callback callback=new BluetoothHidDevice.Callback() {
        @Override public void onAppStatusChanged(BluetoothDevice device, boolean active) {
            if (destroyed) return;
            registered=active; registering=false;
            if (!active) { host=null; connecting=false; sending=false; }
            else if (hid!=null && allowed()) {
                java.util.List<BluetoothDevice> connected=hid.getConnectedDevices();
                if (!connected.isEmpty()) { host=connected.get(0); connecting=false; }
            }
            setStatus(active?(host==null?"Sélectionne ton autoradio":"Connecté : "+host.getName()):"Télécommande inactive : Actualiser"); buttons();
        }
        @Override public void onConnectionStateChanged(BluetoothDevice device,int state) {
            if (destroyed) return;
            if (state==BluetoothProfile.STATE_CONNECTED) { host=device; connecting=false; setStatus("Connecté : "+device.getName()); }
            else if (state==BluetoothProfile.STATE_CONNECTING || state==BluetoothProfile.STATE_DISCONNECTING) { connecting=true; setStatus("Connexion Bluetooth…"); }
            else if (state==BluetoothProfile.STATE_DISCONNECTED) { if (device.equals(host)) host=null; connecting=false; sending=false; setStatus(host==null?"Déconnecté — sélectionne l’autoradio":"Connecté : "+host.getName()); }
            buttons();
        }
        @Override public void onGetReport(BluetoothDevice device, byte type, byte id, int bufferSize) {
            if (hid!=null && allowed() && id==1 && type==1) {
                try { hid.replyReport(device,type,id,new byte[]{0}); } catch (RuntimeException ignored) { }
            }
        }
    };
    private void connectSelected() {
        if (!registered || hid==null || connecting || sending || !allowed()) return;
        int i=selector.getSelectedItemPosition();
        if (host==null && (i<0 || i>=devices.size())) { setStatus("Associe d’abord l’autoradio via Bluetooth"); return; }
        try {
            boolean accepted=host!=null?hid.disconnect(host):hid.connect(devices.get(i));
            if (accepted) {
                connecting=true; setStatus("Demande Bluetooth envoyée…"); buttons();
                handler.postDelayed(() -> { if (connecting) { connecting=false; setStatus("Pas de réponse — réessayer"); buttons(); } },10000);
            } else setStatus("Connexion HID refusée ou indisponible");
        } catch (RuntimeException e) { setStatus("Erreur de connexion Bluetooth"); }
    }
    private void send(int bit) {
        if (!registered || hid==null || host==null || connecting || sending || !allowed()) return;
        BluetoothHidDevice profile=hid; BluetoothDevice target=host;
        try {
            if (!profile.sendReport(target,1,new byte[]{(byte)bit})) { setStatus("Commande non envoyée"); stopRepeat(); return; }
            sending=true; buttons();
            handler.postDelayed(() -> {
                if (destroyed) return;
                try {
                    boolean released=profile.sendReport(target,1,new byte[]{0});
                    if (!released) {
                        setStatus("Relâchement non confirmé — déconnexion");
                        profile.disconnect(target); host=null;
                    } else if (target.equals(host)) setStatus((bit==1?"Volume +":"Volume −")+" envoyé");
                } catch (RuntimeException e) { host=null; setStatus("Connexion perdue"); }
                sending=false; buttons();
            },60);
        } catch (RuntimeException e) { setStatus("Envoi impossible"); stopRepeat(); }
    }
    @Override protected void onDestroy() {
        stopRepeat(); leaveIdle(); destroyed=true; handler.removeCallbacksAndMessages(null);
        if (hid!=null) {
            try { if (allowed()) { if (host!=null) { hid.sendReport(host,1,new byte[]{0}); hid.disconnect(host); } hid.unregisterApp(); } } catch (RuntimeException ignored) { }
            adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE,hid);
        }
        super.onDestroy();
    }
}
