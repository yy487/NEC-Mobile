package org.necmobile;

import android.app.*;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Color;
import android.media.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class PlayerActivity extends Activity implements SurfaceHolder.Callback, AudioManager.OnAudioFocusChangeListener {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService stateIo = Executors.newSingleThreadExecutor();
    private static Future<String> retiringSession;
    private volatile boolean destroyed, closing, nativeStarted;
    private boolean startupQueued;
    private final PlayTime playTime = new PlayTime();
    private final String playSession = UUID.randomUUID().toString();
    private long previousPlayTime;
    private final PlayerSession session=new PlayerSession();
    private final Runnable timeCheckpoint = new Runnable() {
        @Override public void run() {
            if (closing || !session.resumed) return;
            checkpointPlayTime();
            handler.postDelayed(this, 60000);
        }
    };
    private final List<Button> modifiers = new ArrayList<>();
    private SurfaceView surface;
    private ScreenZoom zoom;
    private int speedPercent;
    private GameLibrary.Game playing;
    private final String[] lastDisk={"",""};
    private final int[] lastIndex={0,0};
    private boolean rewindEnabled, rewindPending, offeredMouse;
    private long nextPoint;
    private final Runnable rewindTimer=new Runnable(){
        @Override public void run(){
            if(closing || destroyed || !rewindEnabled)return;
            long elapsed=playTime.elapsed(SystemClock.elapsedRealtime());
            if(!session.appliedPause && nativeStarted && session.ready() && !rewindPending && elapsed>=nextPoint){
                rewindPending=true;
                nextPoint=elapsed+10000;
                stateIo.execute(()->{
                    try{if(!closing)stateSlots().checkpoint();}
                    catch(Exception error){postUi(()->{
                        rewindEnabled=false;handler.removeCallbacks(rewindTimer);
                        toast("本局倒带已暂停 · "+error.getMessage());
                    });}
                    finally{postUi(()->rewindPending=false);}
                });
            }
            handler.postDelayed(this,1000);
        }
    };
    private java.io.File gameDir(){return new java.io.File(getIntent().getStringExtra("directory"));}
    private void toast(String text){Toast.makeText(this,text,Toast.LENGTH_LONG).show();}
    private LinearLayout keyboard;
    private FrameLayout screen;
    private ScrollView controls;
    private LinearLayout mouseDock;
    private LinearLayout portraitDock;
    private Button foldDock;
    private boolean dockHidden;
    private FloatingTools floatingTools;
    private final List<Button> toolKeys = new ArrayList<>();
    private MousePad mousePad;
    private PhysicalMouse physicalMouse;
    private SwipeKeys swipeKeys;
    private final Runnable holdSwipe = () -> { if (touchKeysAllowed()) swipeKeys.hold(SystemClock.uptimeMillis()); };
    private final List<Button> mouseKeys = new ArrayList<>();
    private final Runnable holdMouse = () -> { if (mouseAllowed()) mousePad.longPress(); };
    private boolean mouseEnabled;
    private String inputPreference;
    private static final int INPUT_AUTO = 0, INPUT_MOUSE = 1, INPUT_KEYS = 2;
    private int inputMode, tapKey;
    private int automaticInput, pendingInput = -1, touchPointers;
    private boolean mouseSuggested,detectCdMouse;
    private Button inputSwitch;
    private final Map<View,Integer> touchedKeys = new HashMap<>();
    private InputPresets.Preset inputPreset, suggestedPreset;
    private boolean keypadDirections;
    private int gestureButtons, mouseSpeed;
    private boolean fullKeyboard;
    private final Map<String,String> mediaNames = new HashMap<>();
    private List<Library.Disk> gameDisks = new ArrayList<>();
    private String lastStatus = "", gameName;
    private int platform, mouseButtons;
    private int orientationMode;
    private AudioManager audio;
    private AudioFocusRequest audioFocus;
    private MemoryEditorUi memoryEditor;
    private String displayAspect;
    private int lastGeometry,crtMode;
    private final Runnable rebuildAudio = () -> { if (nativeStarted && !closing) Native.audioChanged(); };
    private final AudioDeviceCallback audioDevices = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] devices) { routeChanged(); }
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] devices) { routeChanged(); }
    };
    private final BroadcastReceiver noisyAudio = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            session.debugLive=false;session.userPaused = true; applyPause();
            if (session.resumed) Toast.makeText(PlayerActivity.this, "耳机已断开，游戏已暂停，可从菜单继续", Toast.LENGTH_LONG).show();
        }
    };
    private final Runnable statusUpdate = new Runnable() {
        @Override public void run() {
            if (closing || !session.resumed) return;
            updateInputMode();
            int startup = Native.startState();
            if (session.starting() && startup == 2) {
                if (getIntent().getBooleanExtra("continueSession", false)) {
                    session.restoreAtStartup(); applyPause();
                    stateIo.execute(() -> {
                        String error = null;
                        try { stateSlots().load(getIntent().getIntExtra("restoreSlot", StateSlots.AUTO)); } catch (Exception exception) { error = exception.getMessage(); }
                        String result = error;
                        postUi(() -> { if (!closing && session.restoring()) completeStartup(result); });
                    });
                } else completeStartup(null);
            }
            if ((session.starting() || session.restoring()) && startup == 3) {
                completeStartup(Native.startError());
            }
            int geometry = Native.videoGeometry();
            if (lastGeometry != geometry) { lastGeometry = geometry; screen.requestLayout(); }
            if ("Sound BIOS ROM missing".equals(Native.takeStartupWarning()))
                Toast.makeText(PlayerActivity.this, "未载入声卡 BIOS。需要声卡 BIOS 的游戏请先导入对应的 ROM，例如 sound86.rom 或 sound.rom，再重新启动。", Toast.LENGTH_LONG).show();
            String text = Native.status();
            if (text.equals(lastStatus)) { handler.postDelayed(this, 700); return; }
            lastStatus = text;
            switch (text) {
                case "Paused": text = session.userPaused ? "已暂停" : null; break;
                case "Disk changes flushed": text = "磁盘写入已提交"; break;
                case "Disk mounted": case "Disk ejected": case "Disk eject failed": case "Disk mount failed":
                case "Disk already in other drive": case "Disk mount failed; drive empty": text = null; break;
                case "Disk write failed": text = "磁盘写入失败"; break;
                case "Reset": text = "已复位"; break;
                case "CRT surface unavailable": crtMode=0; text="设备不支持当前滤镜，已切回原画"; break;
                case "Audio unavailable; emulation continues muted": text = "音频暂不可用，正在尝试恢复"; break;
                default: text = text.contains("failed") ? text : null;
            }
            if (text != null) Toast.makeText(PlayerActivity.this, text, Toast.LENGTH_LONG).show();
            handler.postDelayed(this, 700);
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Future<String> predecessor = retiringSession;
        if (state != null) {
            session.userPaused = state.getBoolean("userPaused");
            if (state.getBoolean("restoreSession")) {
                getIntent().putExtra("continueSession", true);
                getIntent().putExtra("restoreSlot", StateSlots.AUTO);
            }
        }
        String resourceWarning = getIntent().getStringExtra("resourceWarning");
        if (resourceWarning != null && !resourceWarning.isEmpty()) Toast.makeText(this, resourceWarning, Toast.LENGTH_LONG).show();
        String orientation = getIntent().getStringExtra("displayOrientation");
        orientationMode = "LANDSCAPE".equals(orientation) ? 1 : "PORTRAIT".equals(orientation) ? 2 : 0;
        displayAspect = getIntent().getStringExtra("displayAspect");
        applyOrientation();
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        platform = getIntent().getIntExtra("platform", 88);
        String legacyMousePreference = "mouse." + getIntent().getStringExtra("gameId") + "." + platform;
        inputPreference = "input." + getIntent().getStringExtra("gameId") + "." + platform;
        android.content.SharedPreferences input = GameBackup.applyInput(this,gameDir(),getIntent().getStringExtra("gameId"),platform);
        speedPercent=getIntent().getIntExtra("speed",100);
        rewindEnabled=input.getBoolean(inputPreference+".rewind",false);
        if(rewindEnabled){nextPoint=10000;handler.postDelayed(rewindTimer,1000);}
        int previousMode = input.contains(legacyMousePreference) ? (input.getBoolean(legacyMousePreference, false) ? INPUT_MOUSE : INPUT_KEYS) : INPUT_AUTO;
        inputMode = Math.max(INPUT_AUTO, Math.min(INPUT_KEYS, input.getInt(inputPreference, previousMode)));
        tapKey = input.getInt(inputPreference + ".tap", 13) == 32 ? 32 : 13;
        keypadDirections = input.getBoolean(inputPreference + ".keypad", true);
        inputPreset = InputPresets.find(input.getString(inputPreference + ".preset", ""));
        detectCdMouse=platform==98 && !android.text.TextUtils.isEmpty(getIntent().getStringExtra("cd")) &&
            inputMode==INPUT_AUTO && inputPreset==null && !input.contains(inputPreference+".last");
        automaticInput = inputPreset == null ? input.getInt(inputPreference + ".last", INPUT_KEYS) : inputPreset.mouse ? INPUT_MOUSE : INPUT_KEYS;
        automaticInput = automaticInput == INPUT_MOUSE ? INPUT_MOUSE : INPUT_KEYS;
        mouseEnabled = (inputMode == INPUT_AUTO ? automaticInput : inputMode) == INPUT_MOUSE;
        fullKeyboard = input.getBoolean(inputPreference + ".fullKeyboard", false);
        mouseSpeed = Math.max(0, Math.min(2, getSharedPreferences("player", MODE_PRIVATE).getInt("mouseSpeed", 1)));
        crtMode=CrtPicker.valid(input.getInt(inputPreference+".crt",0));
        gameName = getIntent().getStringExtra("gameName");
        if (gameName == null) gameName = "PC-" + platform;
        suggestedPreset = InputPresets.candidate(platform, gameName);
        audio = (AudioManager) getSystemService(AUDIO_SERVICE);
        audioFocus = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAcceptsDelayedFocusGain(true).setWillPauseWhenDucked(true)
                .setOnAudioFocusChangeListener(this, handler).build();
        audio.registerAudioDeviceCallback(audioDevices, handler);
        IntentFilter noisy = new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(noisyAudio, noisy, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(noisyAudio, noisy);
        FrameLayout root = new FrameLayout(this); root.setBackgroundColor(Color.BLACK);
        screen = new FrameLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int width = View.MeasureSpec.getSize(widthSpec), height = View.MeasureSpec.getSize(heightSpec);
                int nativeWidth = lastGeometry >>> 16, nativeHeight = lastGeometry & 65535;
                if (nativeWidth == 0 || nativeHeight == 0) { nativeWidth = 640; nativeHeight = 400; }
                double aspect = "NATIVE".equals(displayAspect) || "INTEGER".equals(displayAspect) ? (double)nativeWidth / nativeHeight : 4.0 / 3;
                int w = Math.min(width, (int)(height * aspect)), h = (int)(w / aspect);
                if ("FILL".equals(displayAspect)) { w = width; h = height; }
                if ("INTEGER".equals(displayAspect)) {
                    int scale = Math.min(width / nativeWidth, height / nativeHeight);
                    if (scale >= 1) { w = nativeWidth * scale; h = nativeHeight * scale; }
                }
                surface.getLayoutParams().width = w;
                surface.getLayoutParams().height = h;
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        screen.setBackgroundColor(Color.BLACK);
        surface = new SurfaceView(this) {
            @Override public void onPointerCaptureChange(boolean captured) {
                super.onPointerCaptureChange(captured);
                if(physicalMouse!=null)physicalMouse.captureChanged(captured);
            }
        };
        surface.getHolder().addCallback(this);
        surface.setFocusable(true); surface.setFocusableInTouchMode(true);
        screen.addView(surface, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        root.addView(screen, new FrameLayout.LayoutParams(-1, -1));
        swipeKeys = new SwipeKeys(24, Native::key);
        swipeKeys.keypad(keypadDirections);
        physicalMouse=new PhysicalMouse(surface,()->mouseAllowed() && session.openDialogs==0 &&
                controls.getVisibility()!=View.VISIBLE && !floatingTools.isExpanded(),()->mouseSpeed,this::sendMouse);
        mousePad = new MousePad(ViewConfiguration.get(this).getScaledTouchSlop(), new MousePad.Sink() {
            public void move(int x, int y) {
                if (mouseAllowed()) sendMouse(x,y);
                else if (touchKeysAllowed() && swipeKeys.move(x, y, SystemClock.uptimeMillis())) {
                    handler.removeCallbacks(holdSwipe);
                    handler.postDelayed(holdSwipe, SwipeKeys.HOLD_DELAY_MS);
                }
            }
            public void buttons(int mask) { gestureButtons = mask; sendMouse(0,0); }
            public void click(int mask) {
                if (mouseAllowed()) {
                    clickMouse(mask);
                } else if (touchKeysAllowed()) {
                    int code = mask == 2 ? (tapKey == 13 ? 32 : 13) : tapKey;
                    Native.key(code, true); Native.key(code, false);
                }
            }
        });
        zoom=new ScreenZoom(surface);
        screen.setOnTouchListener(this::padTouch);
        screen.setOnGenericMotionListener((v,event)->mouseEnabled && physicalMouse.pointer(event));
        controls = new ScrollView(this) {
            @Override protected void onMeasure(int width, int height) {
                boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
                int cap = Math.round(getResources().getDisplayMetrics().heightPixels * (landscape ? 0.86f : 0.48f));
                super.onMeasure(width, View.MeasureSpec.makeMeasureSpec(Math.min(cap, View.MeasureSpec.getSize(height)), View.MeasureSpec.AT_MOST));
            }
        };
        keyboard = Ui.column(this); controls.addView(keyboard);
        controls.setBackground(Ui.background(0xe010151f, Ui.dp(this, 12)));
        controls.setVisibility(View.GONE); root.addView(controls);
        mouseDock = Ui.row(this);
        for (int mask : new int[]{1, 2}) {
            boolean[] touchClick = {false};
            Button button = Ui.button(this, mask == 1 ? "左键" : "右键", () -> { if (!touchClick[0] && mouseAllowed()) clickMouse(mask); });
            button.setTextSize(12); button.setPadding(0, 0, 0, 0);
            button.setOnTouchListener((view, event) -> {
                if (!mouseAllowed()) return true;
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) { mouseButtons |= mask; view.setPressed(true); }
                if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                    mouseButtons &= ~mask; view.setPressed(false);
                    if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                        touchClick[0] = true; view.performClick(); touchClick[0] = false;
                    }
                }
                sendMouse(0,0);
                applyPendingInput(); refreshInputButton(); return true;
            });
            mouseKeys.add(button); mouseDock.addView(button, new LinearLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 38)));
        }
        mouseDock.setAlpha(0.86f); mouseDock.setVisibility(mouseEnabled ? View.VISIBLE : View.GONE); root.addView(mouseDock);
        buildPortraitDock(root);
        floatingTools = new FloatingTools(this,this::releaseToolKeys,this::toolOptions,physicalMouse::release);
        rebuildTools();
        root.addView(floatingTools, new FrameLayout.LayoutParams(-1, -1));
        layoutPlayer();
        buildKeyboard();
        refreshInputButton();
        setContentView(root); immersive();
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::onBackPressed);
        }
        boolean exiting = state != null && state.getBoolean("exiting");
        startupQueued = true;
        stateIo.execute(() -> {
            try {
                if (predecessor != null) {
                    String error = predecessor.get();
                    if (error != null) throw new java.io.IOException("界面重建前的会话保存失败：" + error);
                }
                if (exiting) { postUi(() -> { closing = true; finish(); }); return; }
                if (closing) return;
                String id = getIntent().getStringExtra("gameId");
                GameLibrary.Game game = id == null ? null : new GameLibrary(this, platform).find(id);
                if(game!=null && platform==98 && game.roles.isEmpty()){
                    try{DiskInventory.analyze(game).apply(game);}catch(Exception ignored){}
                }
                List<Library.Disk> disks = game == null ? new Library(this, platform).list() : game.media;
                nativeStarted = Native.start(platform, getIntent().getStringExtra("directory"), getIntent().getStringExtra("disk"), getIntent().getStringExtra("secondDisk"),
                        getIntent().getIntExtra("mode", 0), getIntent().getIntExtra("firstIndex", 0), getIntent().getIntExtra("secondIndex", 0), true);
                if (!nativeStarted) throw new IllegalStateException("已有运行中的内核");
                if(crtMode!=0) Native.crt(crtMode);
                postUi(() -> {
                    if (closing) return;
                    playing=game;
                    previousPlayTime = game == null ? 0 : game.playTimeMillis; gameDisks = disks;
                    for (Library.Disk disk : disks) mediaNames.put(disk.file.getAbsolutePath(), disk.name);
                    statusUpdate.run();
                });
            } catch (Exception error) { postUi(() -> { if (!closing) completeStartup(error.getMessage()); }); }
        });
    }
    private void postUi(Runnable action) {
        if (!destroyed) handler.post(() -> { if (!destroyed && !isDestroyed()) action.run(); });
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("userPaused", session.userPaused);
        state.putBoolean("restoreSession", session.everRunning || getIntent().getBooleanExtra("continueSession", false));
        state.putBoolean("exiting", closing);
        super.onSaveInstanceState(state);
    }
    private void completeStartup(String error) {
        session.started(error==null);
        android.os.ResultReceiver receiver = getIntent().getParcelableExtra("startupReceiver");
        Bundle result = new Bundle();
        if (error == null) result.putString("machineInfo", Native.machineInfo()); else result.putString("error", error);
        if (receiver != null) receiver.send(error == null ? RESULT_OK : RESULT_CANCELED, result);
        if(error==null && getIntent().getBooleanExtra("expectedBitmap",false) && !Native.machineInfo().contains("font loaded: FONT.BMP"))
            dialog().setTitle("配套字库未生效").setMessage("本次启动未加载预期的 BMP 字库，汉化文字可能异常。请从游戏管理重新选择字库后冷启动。").setPositiveButton("知道了",null).show();
        if (error != null) dialog().setTitle("启动未完成").setMessage(error).setPositiveButton("返回游戏库", (a, b) -> stop()).setCancelable(false).show();
        applyPause();
        if(error==null && !getSharedPreferences("player",MODE_PRIVATE).getBoolean("touchHint."+mouseEnabled,false)){
            getSharedPreferences("player",MODE_PRIVATE).edit().putBoolean("touchHint."+mouseEnabled,true).apply();
            Toast.makeText(this,(mouseEnabled?"滑动移动鼠标 · 轻触左击":"滑动输入方向 · 轻触 "+(tapKey==13?"Enter":"空格"))+"\n长按工具球可自定义按键",Toast.LENGTH_LONG).show();
        }
    }
    private boolean mouseAllowed() { return mouseEnabled && nativeStarted && session.resumed && !closing && !session.appliedPause && !session.busy(); }
    private boolean touchKeysAllowed() { return !mouseEnabled && nativeStarted && session.resumed && !closing && !session.appliedPause && !session.busy(); }
    private void releaseToolKeys() {
        for(Button button:toolKeys)releaseTouch(button);
        applyPendingInput(); refreshInputButton();
    }
    private void releaseTouch(View view){
        Integer code=touchedKeys.remove(view);
        if(code!=null && nativeStarted && !touchedKeys.containsValue(code))Native.key(code,false);
        view.setPressed(false);
    }
    private void rebuildTools(){
        releaseToolKeys();toolKeys.clear();inputSwitch=null;
        List<View> shortcuts=new ArrayList<>();
        java.io.File game=new java.io.File(getIntent().getStringExtra("directory"));
        for(String id:ToolRing.layout(this,game)){
            ToolRing.Binding b=ToolRing.binding(id);
            if(id.equals("empty")){
                View empty=new View(this);empty.setVisibility(View.INVISIBLE);shortcuts.add(empty);
            }else if(b.key>=0){
                Button button=key(b.label,b.key,false);button.setEnabled(b.supports(platform));toolKeys.add(button);shortcuts.add(button);
            }else if(id.equals("input")){
                inputSwitch=Ui.button(this,"按键",()->requestInputMode(mouseEnabled?INPUT_KEYS:INPUT_MOUSE));
                inputSwitch.setOnLongClickListener(v->{inputSettings();return true;});shortcuts.add(inputSwitch);
            }else shortcuts.add(Ui.button(this,b.label,()->{
                floatingTools.collapse();
                switch(id){
                    case "menu":menu();break;
                    case "keyboard":toggleKeyboard();break;
                    case "save":stateTask(StateSlots.QUICK,false);break;
                    case "load":stateTask(StateSlots.QUICK,true);break;
                    case "states":states();break;
                    case "speed":speed();break;
                    case "shot":screenshot();break;
                    case "user":userDisk();break;
                    case "previous":previousDisk(1);break;
                    case "rewind":history(true);break;
                    case "undo":history(false);break;
                    case "disks":disks();break;
                    case "driveA":chooseDisk(0);break;
                    case "driveB":chooseDisk(1);break;
                    case "pause":session.userPaused=!session.userPaused;if(!session.userPaused&&!session.focusGranted)requestFocus();applyPause();break;
                }
            }));
        }
        floatingTools.shortcuts(shortcuts);refreshInputButton();
    }
    private void toolOptions(){
        dialog().setTitle("工具球").setItems(new String[]{"自定义本游戏布局","编辑全局布局","打开游戏菜单"},(d,index)->{
            if(index==2)menu();else ToolRing.edit(this,index==0?new java.io.File(getIntent().getStringExtra("directory")):null,
                    platform,this::dialog,this::rebuildTools);
        }).setNegativeButton("关闭",null).show();
    }
    private void buildPortraitDock(FrameLayout root){
        portraitDock=Ui.row(this);portraitDock.setGravity(Gravity.CENTER);
        dockHidden=getSharedPreferences("player",MODE_PRIVATE).getBoolean("portraitKeysHidden",false);
        for(int code:new int[]{13,32}){
            Button button=key(code==13?"Enter":"空格",code,false);
            portraitDock.addView(button,new LinearLayout.LayoutParams(Ui.dp(this,72),Ui.dp(this,44)));
        }
        foldDock=Ui.button(this,dockHidden?"快捷键":"收起",()->{
            dockHidden=!dockHidden;getSharedPreferences("player",MODE_PRIVATE).edit().putBoolean("portraitKeysHidden",dockHidden).apply();
            positionPortraitDock();
        });
        portraitDock.addView(foldDock,new LinearLayout.LayoutParams(Ui.dp(this,72),Ui.dp(this,44)));
        root.addView(portraitDock,new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL));
        root.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->positionPortraitDock());
        surface.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->positionPortraitDock());
    }
    private void positionPortraitDock(){
        int gap=screen.getHeight()-surface.getBottom(),height=Ui.dp(this,44);
        boolean show=screen.getHeight()>screen.getWidth() && gap>=height+Ui.dp(this,16) &&
                controls.getVisibility()!=View.VISIBLE && (floatingTools==null||!floatingTools.isExpanded());
        if(!show && portraitDock.getVisibility()==View.VISIBLE){
            for(int i=0;i<2;i++)releaseTouch(portraitDock.getChildAt(i));
        }
        portraitDock.setVisibility(show?View.VISIBLE:View.GONE);
        if(!show)return;
        portraitDock.setTranslationY(-(gap-height)*.5f);
        for(int i=0;i<2;i++)portraitDock.getChildAt(i).setVisibility(dockHidden?View.GONE:View.VISIBLE);
        String label=dockHidden?"快捷键":"收起";
        if(!android.text.TextUtils.equals(foldDock.getText(),label))foldDock.setText(label);
    }
    private void updateInputMode() {
        if (!nativeStarted || closing) return;
        if(detectCdMouse && inputMode==INPUT_AUTO && inputPreset==null && !mouseEnabled &&
           session.ready() && !session.appliedPause && Native.mouseActivity()){
            detectCdMouse=false;
            pendingInput=INPUT_MOUSE;
            toast("光盘游戏已检测到鼠标 · 轻点左击，工具球可切回按键");
        }
        mouseSuggested = inputMode == INPUT_AUTO && inputPreset == null && suggestedPreset == null && !mouseEnabled &&
                (Native.mouseActivity() || getIntent().getBooleanExtra("mouseHint",false) || (playing!=null && playing.suggestMouse));
        if(mouseSuggested && pendingInput<0 && !offeredMouse && session.ready() && !session.appliedPause){
            offeredMouse=true;
            SharedPreferences prefs=getSharedPreferences("player",MODE_PRIVATE);
            if(!prefs.getBoolean(inputPreference+".mouseOffer",false)){
                prefs.edit().putBoolean(inputPreference+".mouseOffer",true).apply();
                toast("检测到鼠标支持 · 展开工具球，点“试用鼠标”切换触控板");
            }
        }
        applyPendingInput();
        refreshInputButton();
    }
    private void refreshInputButton() {
        if (inputSwitch == null) return;
        String label = pendingInput >= 0 ? "待切换" : mouseEnabled ? "鼠标" : mouseSuggested ? "试用鼠标" : "按键";
        String description = "当前" + (mouseEnabled ? "鼠标" : "滑动按键") + "，点击切换，长按设置";
        if (!android.text.TextUtils.equals(label, inputSwitch.getText())) inputSwitch.setText(label);
        if (!android.text.TextUtils.equals(description, inputSwitch.getContentDescription())) inputSwitch.setContentDescription(description);
    }
    private void requestInputMode(int mode) {
        detectCdMouse=false;
        inputMode = mode;
        int target = mode == INPUT_AUTO ? automaticInput : mode;
        getSharedPreferences("player", MODE_PRIVATE).edit().putInt(inputPreference, mode).apply();
        pendingInput = target;
        applyPendingInput();
        refreshInputButton();
    }
    private void applyPendingInput() {
        if (pendingInput < 0 || touchPointers > 0 || mouseButtons != 0 || gestureButtons != 0 || !touchedKeys.isEmpty()) return;
        int target = pendingInput;
        pendingInput = -1;
        cancelMouse();
        if (nativeStarted) Native.releaseKeys();
        for (Button modifier : modifiers) { modifier.setSelected(false); modifier.setTextColor(Color.WHITE); }
        mouseEnabled = target == INPUT_MOUSE;
        if (inputPreset == null) automaticInput = target;
        mouseSuggested = false;
        getSharedPreferences("player", MODE_PRIVATE).edit().putInt(inputPreference + ".last", target).apply();
        mouseDock.setVisibility(mouseEnabled && controls.getVisibility() != View.VISIBLE ? View.VISIBLE : View.GONE);
    }
    private void inputPresets() {
        List<InputPresets.Preset> choices = new ArrayList<>(Arrays.asList(InputPresets.ALL));
        if (suggestedPreset != null) { choices.remove(suggestedPreset); choices.add(0, suggestedPreset); }
        String[] names = choices.stream().map(preset -> preset.title + (preset == suggestedPreset ? " · 本游戏建议" : "")).toArray(String[]::new);
        dialog().setTitle("操作预设").setItems(names, (picker, index) -> {
            inputPreset = choices.get(index);
            tapKey = inputPreset.tap;
            keypadDirections = inputPreset.keypad;
            fullKeyboard = inputPreset.fullKeyboard;
            automaticInput = inputPreset.mouse ? INPUT_MOUSE : INPUT_KEYS;
            getSharedPreferences("player", MODE_PRIVATE).edit().putString(inputPreference + ".preset", inputPreset.id)
                    .putInt(inputPreference + ".tap", tapKey).putBoolean(inputPreference + ".keypad", keypadDirections)
                    .putBoolean(inputPreference + ".fullKeyboard", fullKeyboard).apply();
            swipeKeys.keypad(keypadDirections);
            buildKeyboard();
            requestInputMode(INPUT_AUTO);
        }).setNegativeButton("返回", null).show();
    }
    private int heldButtons(){return mouseButtons | gestureButtons | physicalMouse.buttons();}
    private void sendMouse(int dx,int dy) {
        if(mouseAllowed()) Native.mouse(dx,dy,heldButtons());
    }
    private void clickMouse(int mask) {
        Native.mouse(0, 0, heldButtons() | mask); sendMouse(0,0);
    }
    private boolean padTouch(View view, MotionEvent event) {
        if (closing || !nativeStarted || session.appliedPause || session.busy()) return true;
        if(mouseEnabled && physicalMouse.pointer(event))return true;
        if(zoom.touch(event,this::cancelMouse))return true;
        int action = event.getActionMasked(), pointer = event.getActionIndex();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) touchPointers = event.getPointerCount();
        float speed = mouseEnabled ? PhysicalMouse.sensitivity(mouseSpeed) : 1f;
        if (action == MotionEvent.ACTION_DOWN) {
            swipeKeys.reset();
            mousePad.down(event.getPointerId(0), event.getX(), event.getY(), event.getEventTime(),
                    speed * 640f / Math.max(1, surface.getWidth()), speed * 400f / Math.max(1, surface.getHeight()));
            if (mouseEnabled) handler.postDelayed(holdMouse, 350);
        } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
            swipeKeys.reset();
            handler.removeCallbacks(holdSwipe);
            handler.removeCallbacks(holdMouse);
            mousePad.another(event.getPointerId(pointer), event.getX(pointer), event.getY(pointer));
        } else if (action == MotionEvent.ACTION_MOVE) {
            for (int history = 0; history < event.getHistorySize(); history++) for (int i = 0; i < event.getPointerCount(); i++)
                mousePad.move(event.getPointerId(i), event.getHistoricalX(i, history), event.getHistoricalY(i, history));
            for (int i = 0; i < event.getPointerCount(); i++) mousePad.move(event.getPointerId(i), event.getX(i), event.getY(i));
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) {
            handler.removeCallbacks(holdMouse);
            mousePad.up(event.getPointerId(pointer), event.getX(pointer), event.getY(pointer), event.getEventTime(), action == MotionEvent.ACTION_UP);
            if (action == MotionEvent.ACTION_UP) { handler.removeCallbacks(holdSwipe); swipeKeys.reset(); }
            if (action == MotionEvent.ACTION_UP) view.performClick();
            touchPointers = action == MotionEvent.ACTION_UP ? 0 : event.getPointerCount() - 1;
            applyPendingInput(); refreshInputButton();
        } else if (action == MotionEvent.ACTION_CANCEL) cancelMouse();
        return true;
    }
    private void cancelMouse() {
        if(physicalMouse!=null) physicalMouse.release();
        handler.removeCallbacks(holdMouse);
        handler.removeCallbacks(holdSwipe);
        if (mousePad != null) mousePad.cancel();
        if (swipeKeys != null) swipeKeys.reset();
        mouseButtons = gestureButtons = 0;
        touchPointers = 0;
        for (Button button : mouseKeys) button.setPressed(false);
        if (nativeStarted) Native.mouse(0, 0, 0);
    }
    private void inputSettings() {
        String auto = inputMode == INPUT_AUTO ? "自动配置 · 当前" + (mouseEnabled ? "鼠标" : "滑动按键") : "自动配置";
        String mouse = "虚拟鼠标（触控板）" + (inputMode == INPUT_MOUSE ? " · 已选" : "");
        String keys = "滑动按键" + (inputMode == INPUT_KEYS ? " · 已选" : "");
        dialog().setTitle("操作方式").setItems(new String[]{auto, mouse, keys, "轻触确认键 · " + (tapKey == 13 ? "Enter" : "空格"),
                "滑动键位 · " + (keypadDirections ? "小键盘 2/4/6/8" : "方向键"), "鼠标速度", "操作预设" + (inputPreset == null ? "" : " · " + inputPreset.title), "操作说明"}, (dialog, choice) -> {
            if (choice <= 2) {
                requestInputMode(choice);
            } else if (choice == 3) dialog().setTitle("轻触确认键").setSingleChoiceItems(new String[]{"Enter", "空格"}, tapKey == 13 ? 0 : 1, (picker, key) -> {
                tapKey = key == 0 ? 13 : 32;
                getSharedPreferences("player", MODE_PRIVATE).edit().putInt(inputPreference + ".tap", tapKey).apply(); picker.dismiss();
            }).setNegativeButton("返回", null).show();
            else if (choice == 4) dialog().setTitle("滑动键位").setSingleChoiceItems(new String[]{"小键盘 2/4/6/8", "方向键 ↑↓←→"}, keypadDirections ? 0 : 1, (picker, layout) -> {
                keypadDirections = layout == 0; swipeKeys.keypad(keypadDirections);
                getSharedPreferences("player", MODE_PRIVATE).edit().putBoolean(inputPreference + ".keypad", keypadDirections).apply(); picker.dismiss();
            }).setNegativeButton("返回", null).show();
            else if (choice == 5) dialog().setTitle("鼠标速度").setSingleChoiceItems(new String[]{"慢速", "标准", "快速"}, mouseSpeed, (picker, speed) -> {
                mouseSpeed = speed; getSharedPreferences("player", MODE_PRIVATE).edit().putInt("mouseSpeed", speed).apply(); picker.dismiss();
            }).setNegativeButton("返回", null).show();
            else if (choice == 6) inputPresets();
            else dialog().setTitle("操作说明").setMessage("自动配置优先使用已套用的操作预设，其次沿用上次操作方式。光盘游戏首次检测到完整鼠标通信时自动启用触控板，其他游戏会提示试用鼠标。\n\n滑动按键\n滑动立即输入一次方向，保持触摸 420 毫秒后持续按住该方向，松手立即释放。向另一方向滑动可转向。单指轻触发送所选确认键，双指轻触发送另一确认键。\n\n虚拟鼠标\n滑动移动光标，轻触左击，双指右击，长按拖动。左右键按钮可按住配合滑动。\n\n外接鼠标\n切到鼠标模式，点击画面捕获。首次点击只捕获，之后可用左右键和拖动。按中键、返回或 Ctrl+H 释放。\n\n点击运行界面的按键／鼠标按钮可切换，长按打开操作设置。切换在当前触摸结束后生效。")
                    .setPositiveButton("知道了", null).show();
        }).setNegativeButton("返回游戏", null).show();
    }
    private Button key(String name, int code, boolean modifier) {
        Button button = Ui.button(this, name, () -> {});
        button.setPadding(0, 0, 0, 0);
        button.setTextSize(12);
        if (modifier) {
            modifiers.add(button);
            button.setOnClickListener(view -> {
                boolean selected = !button.isSelected(); button.setSelected(selected);
                button.setTextColor(selected ? Ui.ACCENT : Color.WHITE);
                Native.key(code, selected);
            });
        } else {
            boolean[] touchClick={false};
            boolean shortDirection = getIntent().getBooleanExtra("shortDirections", false) &&
                    ((code>=273 && code<=276)||code==258||code==260||code==262||code==264);
            Runnable holdDirection = () -> {
                if (touchedKeys.containsKey(button) && !session.appliedPause && !closing) Native.key(code, true);
            };
            button.setOnTouchListener((view, event) -> {
                if (closing) return true;
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    if(!nativeStarted||session.appliedPause||session.busy())return true;
                    boolean first=!touchedKeys.containsValue(code);
                    touchedKeys.put(view,code);if(first)Native.key(code,true);view.setPressed(true);
                    if (shortDirection && first) {
                        Native.key(code, false);
                        handler.removeCallbacks(holdDirection);
                        handler.postDelayed(holdDirection, SwipeKeys.HOLD_DELAY_MS);
                    }
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    if(!touchedKeys.containsKey(view)){view.setPressed(false);return true;}
                    if (shortDirection) handler.removeCallbacks(holdDirection);
                    releaseTouch(view);
                    if (action == MotionEvent.ACTION_UP) {touchClick[0]=true;view.performClick();touchClick[0]=false;}
                    applyPendingInput(); refreshInputButton();
                }
                return true;
            });
            button.setOnClickListener(v->{
                if(!touchClick[0] && nativeStarted && !closing && !session.appliedPause && !session.busy()){Native.key(code,true);Native.key(code,false);}
            });
        }
        return button;
    }
    private void keyRow(String labels, int[] codes, boolean sticky) {
        String[] names = labels.split(" ");
        LinearLayout row = Ui.row(this);
        for (int i = 0; i < names.length; i++)
            row.addView(key(names[i], codes[i], sticky), new LinearLayout.LayoutParams(0, Ui.dp(this, 42), 1));
        keyboard.addView(row);
    }
    private void letters(String letters) {
        LinearLayout row = Ui.row(this);
        for (int i = 0; i < letters.length(); i++) {
            char letter = letters.charAt(i);
            row.addView(key(String.valueOf(letter).toUpperCase(Locale.ROOT), letter, false), new LinearLayout.LayoutParams(0, Ui.dp(this, 40), 1));
        }
        keyboard.addView(row);
    }
    private void buildKeyboard() {
        cancelMouse();
        keyboard.removeAllViews(); modifiers.clear();
        touchedKeys.clear();
        Native.releaseKeys();
        if (fullKeyboard) {
            letters("1234567890"); letters("qwertyuiop"); letters("asdfghjkl"); letters("zxcvbnm");
            keyRow("@ [ ] \\ - ^ : ; , . / _", new int[]{64, 91, 93, 92, 45, 94, 58, 59, 44, 46, 47, 95}, false);
        }
        keyRow("Esc F1 F2 F3 F4 F5", new int[]{27, 282, 283, 284, 285, 286}, false);
        if (platform == 88 && !fullKeyboard) letters("1234567890");
        if (platform == 98 && fullKeyboard) keyRow("F6 F7 F8 F9 F10", new int[]{287, 288, 289, 290, 291}, false);
        keyRow("← ↑ ↓ → 空格 Enter", new int[]{276, 273, 274, 275, 32, 13}, false);
        keyRow("SHIFT CTRL KANA", new int[]{304, 306, 302}, true);
        LinearLayout bottom = Ui.row(this);
        bottom.addView(key("BS", 8, false), new LinearLayout.LayoutParams(0, Ui.dp(this, 40), 1));
        bottom.addView(key("TAB", 9, false), new LinearLayout.LayoutParams(0, Ui.dp(this, 40), 1));
        bottom.addView(key("STOP", 19, false), new LinearLayout.LayoutParams(0, Ui.dp(this, 40), 1));
        bottom.addView(Ui.button(this, fullKeyboard ? "精简键盘" : "完整键盘", () -> { fullKeyboard = !fullKeyboard; buildKeyboard(); }), new LinearLayout.LayoutParams(0, Ui.dp(this, 40), 2));
        keyboard.addView(bottom);
    }
    private void applyPause() {
        cancelMouse();
        if (floatingTools != null) floatingTools.cancelInteraction();
        if (!nativeStarted || closing) { playTime.running(false, SystemClock.elapsedRealtime()); return; }
        boolean shouldPause = session.shouldPause();
        if (session.applyPause(shouldPause)) Native.pause(shouldPause);
        playTime.running(!shouldPause, SystemClock.elapsedRealtime());
        if (shouldPause) { touchedKeys.clear(); applyPendingInput(); refreshInputButton(); }
        for (Button modifier : modifiers) { modifier.setSelected(false); modifier.setTextColor(Color.WHITE); }
    }
    private void checkpointPlayTime() {
        long elapsed = playTime.elapsed(SystemClock.elapsedRealtime());
        String id = getIntent().getStringExtra("gameId");
        if (elapsed <= 0 || id == null) return;
        stateIo.execute(() -> {
            try { new GameLibrary(this, platform).recordPlayTime(id, playSession, elapsed); }
            catch (Exception error) { android.util.Log.w("NECMobile", "Play time could not be saved", error); }
        });
    }
    private AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(this) {
            @Override public AlertDialog show() {
                session.openDialogs++; applyPause();
                AlertDialog opened = super.show();
                opened.setOnDismissListener(ignored -> {
                    session.openDialogs = Math.max(0, session.openDialogs - 1); applyPause();
                });
                return opened;
            }
        };
    }
    private void menu() {
        long elapsed = playTime.elapsed(SystemClock.elapsedRealtime());
        Map<String,Runnable> items=new LinkedHashMap<>();
        items.put("即时存档 / 读档",this::states);
        items.put("撤销读档 / 倒带",()->dialog().setTitle("恢复进度")
                .setItems(new String[]{"撤销读档","游戏倒带 · "+(rewindEnabled?"已开启":"已关闭")},(d,i)->history(i==1)).show());
        items.put("更换 / 取出磁盘",this::disks);
        items.put(session.userPaused || !session.focusGranted ? "继续运行" : "暂停",()->{
            session.userPaused = !(session.userPaused || !session.focusGranted);
            if (!session.userPaused && !session.focusGranted) requestFocus();
            applyPause();
        });
        items.put("变速 · "+speedLabel(),this::speed);
        items.put("截图 / 相册 / 画面",()->dialog().setTitle("游戏画面")
                .setItems(new String[]{"保存截图","查看相册","还原双指缩放","屏幕方向","画面比例","将当前画面设为封面","CRT 滤镜 · "+CrtPicker.label(crtMode)},(d,i)->{
                    switch(i){
                        case 0:screenshot();break;
                        case 1:GameAlbum.open(this,gameDir(),this::dialog);break;
                        case 2:zoom.reset();break;
                        case 3:orientationSettings();break;
                        case 4:aspectSettings();break;
                        case 5:captureCover();break;
                        case 6:CrtPicker.show(this,dialog(),crtMode,mode->{
                            if(mode==crtMode)return;
                            crtMode=mode;
                            Native.crt(mode);
                            getSharedPreferences("player",MODE_PRIVATE).edit().putInt(inputPreference+".crt",mode).apply();
                        });break;
                    }
                }).show());
        items.put("操作方式 / 鼠标",this::inputSettings);
        items.put("数值修改器",()->{
            if (memoryEditor==null) memoryEditor=new MemoryEditorUi(this,this::dialog,stateIo,gameDir(),()->session.revision++);
            memoryEditor.open();
        });
        items.put("Debug · 运行调试",()->new PlayerDebug(this,platform,playing,session,stateIo,this::applyPause).open());
        items.put("更多设置",this::moreSettings);
        items.put("退出游戏",this::confirmExit);
        String[] labels=items.keySet().toArray(new String[0]);
        dialog().setTitle(gameName + "\n本次 " + PlayTime.format(elapsed) + " · 累计 " + PlayTime.format(previousPlayTime + elapsed))
                .setItems(labels,(d,i)->items.get(labels[i]).run()).setNegativeButton("返回游戏",null).show();
    }
    private void orientationSettings(){
        dialog().setTitle("屏幕方向")
                        .setSingleChoiceItems(new String[]{"自动旋转", "固定横屏", "固定竖屏"}, orientationMode, (picker, choice) -> {
                            orientationMode = choice;
                            saveDisplayOption("display_orientation", new String[]{"AUTO", "LANDSCAPE", "PORTRAIT"}[choice]);
                            applyOrientation(); picker.dismiss();
                        }).setNegativeButton("取消", null).show();
    }
    private void moreSettings(){
        dialog().setTitle("更多设置")
                    .setItems(new String[]{"提交磁盘写入", "复位机器", "自定义工具球", "恢复声音输出", "本游戏音源设置", "实际音频输出","启动兼容性反馈"}, (settings, which) -> {
                        if(which==6){ reportBoot(); return; }
                        if (which == 0) Native.flush();
                        else if (which == 2) toolOptions();
                        else if (which == 3) { Native.audioChanged(); requestFocus(); applyPause(); }
                        else if (which == 4) soundSettings();
                        else if (which == 5) dialog().setTitle("实际音频输出").setMessage(HostAudio.route(this, Native.audioDevice()) + "\n\n" + Native.audioInfo()).setPositiveButton("关闭", null).show();
                        else dialog().setTitle("复位机器？").setMessage("尚未在游戏内保存的进度会丢失。")
                                .setPositiveButton("复位", (a, b) -> { session.revision++; Native.reset(); }).setNegativeButton("取消", null).show();
                    }).setNegativeButton("关闭", null).show();
    }
    private StateSlots stateSlots() { return new StateSlots(new java.io.File(getIntent().getStringExtra("directory"))); }
    private String speedLabel(){return speedPercent==0 ? "全速" : speedPercent+"%";}
    private void speed(){
        int[] values={50,100,150,200,0};
        int selected=0;
        for(int i=0;i<values.length;i++)if(speedPercent==values[i])selected=i;
        dialog().setTitle("本局速度 · 立即生效").setSingleChoiceItems(new String[]{"50%","100%","150%","200%","全速 · 静音"},selected,(d,i)->{
            speedPercent=values[i];Native.speed(speedPercent);d.dismiss();toast("模拟速度 · "+speedLabel());
        }).setNegativeButton("取消",null).show();
    }
    private void screenshot(){
        stateIo.execute(()->{
            try {GameAlbum.save(gameDir());postUi(()->toast("截图已保存到本游戏相册"));}
            catch(Exception e){postUi(()->toast("截图失败 · "+e.getMessage()));}
        });
    }
    private void history(boolean rewind){
        if(session.busy() || closing)return;
        AlertDialog loading=dialog().setTitle("读取历史…").setCancelable(false).show();
        stateIo.execute(()->{
            StateSlots slots=stateSlots();
            int[] ids=slots.history(rewind);
            List<android.graphics.Bitmap> previews=new ArrayList<>();
            List<String> labels=new ArrayList<>();
            for(int id:ids){previews.add(slots.thumbnail(id));labels.add(slots.label(id));}
            postUi(()->{
                if(closing){loading.dismiss();return;}
                LinearLayout body=Ui.column(this);
                TextView hint=new TextView(this);
                hint.setText((rewind?"运行中每 10 秒保留一个进度，最多 6 个。回退会移除选中及更新的倒带点。":"读档前保留最近 3 次进度，点击一项撤销。")+
                    "磁盘上的写入不会回退。"+(ids.length==0?"\n暂无历史记录":""));
                hint.setPadding(24,12,24,12);body.addView(hint);
                AlertDialog[] root={null};
                for(int n=0;n<ids.length;n++){
                    int id=ids[n];String label=labels.get(n);
                    LinearLayout line=Ui.row(this);
                    ImageView preview=new ImageView(this);preview.setImageBitmap(previews.get(n));
                    line.addView(preview,Ui.dp(this,104),Ui.dp(this,72));
                    line.addView(Ui.button(this,label,()->{
                        dialog().setTitle("恢复所选进度？").setMessage(label+"\n磁盘内容保持当前状态。")
                            .setPositiveButton("恢复",(d,w)->{stateTask(id,true);root[0].dismiss();})
                            .setNegativeButton("取消",null).show();
                    }),new LinearLayout.LayoutParams(0,Ui.dp(this,72),1));
                    body.addView(line);
                }
                ScrollView scroll=new ScrollView(this);scroll.addView(body);
                AlertDialog.Builder menu=dialog().setTitle(rewind?"游戏倒带":"撤销读档").setView(scroll).setNegativeButton("关闭",null);
                if(rewind)menu.setPositiveButton(rewindEnabled?"停用倒带":"开启倒带",(d,w)->{
                    rewindEnabled=!rewindEnabled;
                    getSharedPreferences("player",MODE_PRIVATE).edit().putBoolean(inputPreference+".rewind",rewindEnabled).apply();
                    handler.removeCallbacks(rewindTimer);
                    if(rewindEnabled){nextPoint=playTime.elapsed(SystemClock.elapsedRealtime())+10000;handler.postDelayed(rewindTimer,1000);}
                });
                root[0]=menu.show();loading.dismiss();
            });
        });
    }
    private void states() {
        if (session.busy()) return;
        StateSlots slots=stateSlots();
        java.util.function.IntConsumer choose=slot -> {
            dialog().setTitle(slots.label(slot)).setItems(new String[]{"保存当前进度","读取此槽","删除此槽","编辑存档备注"},(actions,choice)-> {
                if (choice==0) {
                    boolean occupied=true;
                    try { occupied=slots.folder(slot)!=null; } catch (Exception ignored) { }
                    if (!occupied) stateTask(slot,false);
                    else dialog().setTitle("覆盖"+StateSlots.title(slot)+"？").setMessage("将用当前进度替换这个槽的即时档。")
                            .setPositiveButton("保存",(a,b)->stateTask(slot,false)).setNegativeButton("取消",null).show();
                } else if (choice==1) {
                    try { if (slots.folder(slot)==null) { Toast.makeText(this,"此槽没有存档",Toast.LENGTH_SHORT).show(); return; } }
                    catch (Exception error) { dialog().setTitle("无法读档").setMessage(error.getMessage()).setPositiveButton("知道了",null).show(); return; }
                    dialog().setTitle("读取"+StateSlots.title(slot)+"？").setMessage("将恢复机器状态及当时的装盘组合，当前未保存的进度会被替换。磁盘里的游戏内存档不会回退。")
                            .setPositiveButton("读取",(a,b)->stateTask(slot,true)).setNegativeButton("取消",null).show();
                } else if (choice == 3) {
                    try {
                        java.io.File saved = slots.folder(slot);
                        if (saved == null) throw new java.io.IOException("请先保存进度，再添加备注");
                        EditText field = new EditText(this); field.setSingleLine(true);
                        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(120)});
                        field.setText(slots.note(slot)); field.setHint("例如：第二章选项前");
                        dialog().setTitle("存档备注").setView(field).setPositiveButton("保存",(d,w)-> {
                            try { slots.note(slot, saved, field.getText().toString()); states(); }
                            catch (Exception e) { Toast.makeText(this,e.getMessage(),Toast.LENGTH_LONG).show(); }
                        }).setNegativeButton("取消",null).show();
                    } catch (Exception e) { Toast.makeText(this,e.getMessage(),Toast.LENGTH_LONG).show(); }
                } else dialog().setTitle("删除"+StateSlots.title(slot)+"？").setMessage("将删除所选即时档。")
                        .setPositiveButton("删除",(a,b)-> {
                            try { slots.remove(slot); } catch (Exception error) { Toast.makeText(this,error.getMessage(),Toast.LENGTH_LONG).show(); }
                        }).setNegativeButton("取消",null).show();
            }).setNegativeButton("返回游戏",null).show();
        };
        LinearLayout grid=Ui.column(this); grid.setPadding(Ui.dp(this,16),0,Ui.dp(this,16),0);
        AlertDialog[] picker={null};
        for (int row=0;row<4;++row) {
            LinearLayout line=Ui.row(this);
            for (int column=0;column<2;++column) {
                int slot=row<3 ? row*2+column+1 : column==0 ? StateSlots.QUICK : StateSlots.AUTO;
                String label=slots.label(slot);
                Button button=Ui.button(this,label.replace(" · ","\n"),()-> { choose.accept(slot); picker[0].dismiss(); });
                button.setContentDescription(label);
                LinearLayout cell=Ui.column(this);
                ImageView preview=new ImageView(this);
                preview.setAdjustViewBounds(true);
                preview.setOnClickListener(v->button.performClick());
                cell.addView(preview,new LinearLayout.LayoutParams(-1,Ui.dp(this,78)));
                stateIo.execute(()->{
                    android.graphics.Bitmap image=slots.thumbnail(slot);
                    postUi(()->{if(image!=null)preview.setImageBitmap(image);else preview.setVisibility(View.GONE);});
                });
                cell.addView(button,new LinearLayout.LayoutParams(-1,-2));
                line.addView(cell,new LinearLayout.LayoutParams(0,-2,1));
            }
            grid.addView(line);
        }
        ScrollView scroll = new ScrollView(this); scroll.addView(grid);
        try {
            if (slots.folder(StateSlots.BEFORE_RESTART) != null)
                grid.addView(Ui.button(this, slots.label(StateSlots.BEFORE_RESTART), () -> {
                    choose.accept(StateSlots.BEFORE_RESTART); picker[0].dismiss();
                }));
        } catch (java.io.IOException damaged) {
            grid.addView(Ui.button(this, "切换前进度 · 无法读取", () -> { choose.accept(StateSlots.BEFORE_RESTART); picker[0].dismiss(); }));
        }
        picker[0]=dialog().setTitle("即时存档 / 读档").setView(scroll).setNeutralButton("说明",(a,b)->dialog().setTitle("即时存档").setMessage("每款游戏有 6 个手动槽、1 个独立快速槽和 1 个自动会话槽。工具球中的快存、快读按键直接操作快速槽。退出和切到后台时自动保存会话，下次启动可选择继续。\n\n即时档恢复机器状态及装盘组合，磁盘里的写入不会回退。覆盖时旧槽保留到保存成功，读档失败时尝试恢复读档前的进度。\n\n机器或硬盘环境不同时，会按存档配置重新启动游玩进程。卸载或移除游戏会删除这些槽。")
                .setPositiveButton("知道了",null).show()).setNegativeButton("返回游戏",null).show();
    }
    private void stateTask(int slot,boolean load) {
        if (session.busy() || closing) return;
        session.beginOperation(); applyPause();
        AlertDialog progress=dialog().setTitle(load ? "正在读档…" : "正在保存…").setMessage(StateSlots.title(slot)).setCancelable(false).show();
        stateIo.execute(()-> {
            String error=null;
            boolean restart = false;
            try { if (load) stateSlots().loadWithUndo(slot); else stateSlots().save(slot); }
            catch (StateSlots.RestartRequired required) { restart = true; }
            catch (Exception exception) { error=exception.getMessage(); }
            String result=error;
            boolean restartRequired = restart;
            postUi(()-> {
                session.finishOperation();
                if (isFinishing() || closing) { progress.dismiss(); return; }
                if (restartRequired) {
                    progress.dismiss(); restartForState(slot); return;
                }
                if (result!=null) dialog().setTitle(load ? "读档未完成" : "保存未完成").setMessage(result).setPositiveButton("知道了",null).show();
                else {
                    if (load){session.revision++;Arrays.fill(lastDisk,"");}
                    Toast.makeText(this, (load ? "已读取 · " : "已保存 · ") + StateSlots.title(slot), Toast.LENGTH_SHORT).show();
                }
                progress.dismiss();
                if (session.takePendingSave()) saveAutomatic();
                applyPause();
            });
        });
    }
    private void restartForState(int slot) {
        session.beginOperation(); applyPause(); checkpointPlayTime();
        AlertDialog progress = dialog().setTitle("正在保护切换前进度…").setCancelable(false).show();
        stateIo.execute(() -> {
            try {
                GameLibrary.Game game = new GameLibrary(this, platform).find(getIntent().getStringExtra("gameId"));
                if (game == null) throw new java.io.IOException("找不到本游戏记录");
                StateSlots slots = stateSlots();
                slots.restore(game, platform, slot);
                slots.save(slot == StateSlots.AUTO ? StateSlots.BEFORE_RESTART : StateSlots.AUTO);
            } catch (Exception failure) {
                postUi(() -> {
                    session.finishOperation();
                    dialog().setTitle("未能切换存档，当前进度已保留").setMessage(failure.getMessage()).setPositiveButton("返回游戏", null).show();
                    progress.dismiss();
                    if (session.takePendingSave()) saveAutomatic();
                    applyPause();
                });
                return;
            }
            postUi(() -> {
                closing = true; handler.removeCallbacks(statusUpdate); progress.dismiss();
                stateIo.execute(() -> {
                    Native.stop();
                    postUi(() -> {
                        Intent result = new Intent(); result.putExtra("restoreSlot", slot);
                        result.putExtra("gameId", getIntent().getStringExtra("gameId"));
                        setResult(RESULT_OK, result); finish();
                    });
                });
            });
        });
    }
    private void soundSettings() {
        String id=getIntent().getStringExtra("gameId");
        new Thread(()-> {
            try {
                GameLibrary library=new GameLibrary(this,platform); GameLibrary.Game game=library.find(id);
                if (game==null) throw new java.io.IOException("找不到本游戏记录");
                Map<String,String> previous = new HashMap<>(game.machineOptions);
                postUi(()-> { if (closing || isFinishing()) return;
                    new MachineSettings(this,game,platform,this::dialog,changed -> {
                        Map<String,String> delta = new HashMap<>();
                        for (MachineOptions.Option option : MachineOptions.all(platform))
                            if (!Objects.equals(previous.get(option.key), changed.machineOptions.get(option.key))) delta.put(option.key, changed.machineOptions.get(option.key));
                        previous.clear(); previous.putAll(changed.machineOptions);
                        stateIo.execute(()-> {
                        String message="音源设置已保存，下次启动生效";
                        try { library.updateGame(id, current -> {
                            for (Map.Entry<String,String> setting : delta.entrySet())
                                if (setting.getValue() == null) current.machineOptions.remove(setting.getKey());
                                else current.machineOptions.put(setting.getKey(), setting.getValue());
                        }); } catch (Exception error) { message=error.getMessage(); }
                        String result=message; postUi(()-> { if (!closing) Toast.makeText(this,result,Toast.LENGTH_LONG).show(); });
                    }); }).sound();
                });
            } catch (Exception error) { postUi(()-> { if (!closing) Toast.makeText(this,error.getMessage(),Toast.LENGTH_LONG).show(); }); }
        },"read-machine-settings").start();
    }
    private void captureCover() {
        String id = getIntent().getStringExtra("gameId");
        if (id == null || !surface.getHolder().getSurface().isValid()) return;
        int width = Math.max(1, surface.getWidth()), height = Math.max(1, surface.getHeight());
        float scale = Math.min(1f, 640f / width);
        android.graphics.Bitmap image = android.graphics.Bitmap.createBitmap(Math.max(1, Math.round(width * scale)), Math.max(1, Math.round(height * scale)), android.graphics.Bitmap.Config.ARGB_8888);
        PixelCopy.request(surface, image, result -> {
            if (result != PixelCopy.SUCCESS) { image.recycle(); Toast.makeText(this, "未能取得当前画面", Toast.LENGTH_SHORT).show(); return; }
            new Thread(() -> {
                String message = "已设为游戏封面";
                android.util.AtomicFile output = null; java.io.FileOutputStream stream = null;
                try {
                    GameLibrary library = new GameLibrary(this, platform); GameLibrary.Game game = library.find(id);
                    if (game == null) throw new java.io.IOException("游戏记录不存在");
                    java.io.File folder = library.directory(game); folder.mkdirs();
                    output = new android.util.AtomicFile(new java.io.File(folder, "cover.png")); stream = output.startWrite();
                    if (!image.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, stream)) throw new java.io.IOException("封面保存失败");
                    output.finishWrite(stream); stream = null;
                } catch (Exception exception) {
                    if (output != null && stream != null) output.failWrite(stream);
                    message = exception.getMessage();
                } finally { image.recycle(); }
                String text = message; postUi(() -> Toast.makeText(this, text, Toast.LENGTH_SHORT).show());
            }, "cover-save").start();
        }, handler);
    }
    private void applyOrientation() {
        if (orientationMode < 0 || orientationMode > 2) orientationMode = 0;
        setRequestedOrientation(orientationMode == 1 ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE :
                orientationMode == 2 ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
    }
    private void saveDisplayOption(String key, String value) {
        stateIo.execute(() -> {
            try { new GameLibrary(this, platform).updateGame(getIntent().getStringExtra("gameId"), game -> game.machineOptions.put(key, value)); }
            catch (Exception error) { postUi(() -> { if (!closing) Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show(); }); }
        });
    }
    private void aspectSettings() {
        String[] values = {"4:3", "NATIVE", "FILL", "INTEGER"};
        dialog().setTitle("画面比例").setSingleChoiceItems(new String[]{"4:3", "原始像素比例", "填满屏幕", "整数缩放"}, Arrays.asList(values).indexOf(displayAspect), (picker, choice) -> {
            displayAspect = values[choice]; saveDisplayOption("display_aspect", displayAspect); screen.requestLayout(); picker.dismiss();
        }).setNegativeButton("取消", null).show();
    }
    private void reportBoot() {
        String hard=getIntent().getStringExtra("disk");
        if(platform!=98 || hard==null || !hard.toLowerCase(Locale.ROOT).endsWith(".hdi")){
            dialog().setTitle("启动兼容性").setMessage("请从游戏管理检查启动文件、系统盘和盘位。").setPositiveButton("知道了",null).show();
            return;
        }
        dialog().setTitle("当前硬盘的启动结果").setItems(new String[]{"已进入游戏正文","片头后黑屏或反复要求换盘"},(d,i)->{
            String file=new java.io.File(hard).getName();
            stateIo.execute(()->{
                try {
                    new GameLibrary(this,platform).updateGame(getIntent().getStringExtra("gameId"),game->{
                        if(game.disk(file)==null)throw new java.io.IOException("硬盘记录已变化");
                        game.confirmedDisk=i==0 ? file : "";
                    });
                    postUi(()->Toast.makeText(this,i==0?"已记录本盘可进入游戏":"请退出后从游戏管理 → 启动环境与盘位调整辅助 B 盘，再重新启动",Toast.LENGTH_LONG).show());
                } catch(Exception error){ postUi(()->Toast.makeText(this,error.getMessage(),Toast.LENGTH_LONG).show()); }
            });
        }).show();
    }
    private void saveAutomatic() {
        if (closing || !session.beginAutoSave()) return;
        applyPause();
        long revision = session.revision;
        stateIo.execute(() -> {
            String error = null;
            try { stateSlots().save(StateSlots.AUTO); session.autoSavedRevision = revision; } catch (Exception exception) { error = exception.getMessage(); }
            String result = error;
            postUi(() -> {
                session.finishOperation();
                if (closing) return;
                if (result != null) Toast.makeText(this, "会话保存未完成：" + result, Toast.LENGTH_LONG).show();
                applyPause();
            });
        });
    }
    private void layoutPlayer() {
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        int panelWidth = Math.min(Ui.dp(this, 320), getResources().getDisplayMetrics().widthPixels * 2 / 5);
        FrameLayout.LayoutParams panel = new FrameLayout.LayoutParams(landscape ? panelWidth : -1, -2, Gravity.BOTTOM | Gravity.END);
        panel.setMargins(Ui.dp(this, 4), 0, Ui.dp(this, 4), Ui.dp(this, 48));
        controls.setLayoutParams(panel);
        FrameLayout.LayoutParams mouse = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        int width = getResources().getDisplayMetrics().widthPixels;
        mouse.setMargins(Ui.dp(this, 6), 0, 0, Ui.dp(this, width < Ui.dp(this, 400) ? 48 : 6));
        mouseDock.setLayoutParams(mouse);
    }
    private void toggleKeyboard() {
        cancelMouse();
        controls.setVisibility(controls.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        positionPortraitDock();
        mouseDock.setVisibility(mouseEnabled && controls.getVisibility() != View.VISIBLE ? View.VISIBLE : View.GONE);
        if (controls.getVisibility() != View.VISIBLE) { touchedKeys.clear(); Native.releaseKeys(); }
        for (Button modifier : modifiers) { modifier.setSelected(false); modifier.setTextColor(Color.WHITE); }
    }
    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY |
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }
    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused); if (focused) immersive();
        else if(physicalMouse!=null) cancelMouse();
    }
    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        cancelMouse();
        zoom.reset();layoutPlayer(); immersive();
        floatingTools.cancelInteraction();
    }
    private String role(Library.Disk disk){
        if(playing==null)return "";
        String role=playing.roles.getOrDefault(disk.file.getName(),"");
        if(role.isEmpty() && playing.generatedMedia.containsKey(disk.file.getName()))
            role=playing.generatedMedia.get(disk.file.getName()).role.equals("save")?"空白存档盘":"";
        return role.isEmpty() ? "" : " · "+role;
    }
    private Library.Disk byPath(String path){
        for(Library.Disk disk:gameDisks)if(disk.file.getAbsolutePath().equals(path))return disk;
        return null;
    }
    private void userDisk(){
        Library.Disk user=playing==null ? null : playing.disk(playing.userDisk);
        if(user==null){chooseDisk(1);return;}
        if(user.file.getAbsolutePath().equals(Native.disk(1))){toast("用户盘已在软驱 B");return;}
        mountDisk(1,user.file.getAbsolutePath(),0);
    }
    private void previousDisk(int drive){
        if(byPath(lastDisk[drive])==null){toast("本次会话还没有上张盘");return;}
        mountDisk(drive,lastDisk[drive],lastIndex[drive]);
    }
    private void disks() {
        List<String> labels=new ArrayList<>();
        for (int drive = 0; drive < 2; drive++) {
            String path = Native.disk(drive);
            String name = mediaNames.getOrDefault(path, new java.io.File(path).getName());
            int index = Native.diskIndex(drive);
            Library.Disk disk=byPath(path);
            if(disk!=null)name=disk.label(index)+role(disk);
            labels.add((drive == 0 ? "软驱 A：" : "软驱 B：") + (path.isEmpty() ? "空" : name));
        }
        List<Runnable> actions=new ArrayList<>();
        actions.add(()->chooseDisk(0));actions.add(()->chooseDisk(1));
        Library.Disk user=playing==null?null:playing.disk(playing.userDisk);
        if(user!=null && !Native.disk(1).equals(user.file.getAbsolutePath())){
            labels.add("B 换入用户盘 · "+user.name);actions.add(this::userDisk);
        }
        for(int i=0;i<2;i++){
            int drive=i;Library.Disk previous=byPath(lastDisk[i]);
            if(previous==null)continue;
            labels.add((i==0?"A":"B")+" 换回 · "+previous.label(lastIndex[i]));
            actions.add(()->previousDisk(drive));
        }
        CdRom cd=playing==null?null:playing.disc(getIntent().getStringExtra("cd"));
        String title="更换 / 取出磁盘"+(cd==null?"":"\nCD-ROM · "+cd.label()+" · 只读");
        AlertDialog.Builder picker = dialog().setTitle(title).setItems(labels.toArray(new String[0]), (choose, i) -> actions.get(i).run()).setNegativeButton("返回游戏", null);
        if (platform == 98) picker.setNeutralButton("新建存档盘", (dialog, which) -> createSaveDisk());
        picker.show();
    }
    private void mountDisk(int drive, String path, int index) {
        if (session.busy() || closing) return;
        String old=Native.disk(drive);
        Library.Disk current=byPath(old);
        if(current!=null && role(current).contains("系统盘")){
            dialog().setTitle("换出系统盘？").setMessage("仅在游戏提示换盘时操作，继续运行可能需要换回此盘。")
                .setPositiveButton("换出",(d,w)->changeDisk(drive,path,index)).setNegativeButton("取消",null).show();
        }else changeDisk(drive,path,index);
    }
    private void changeDisk(int drive,String path,int index){
        if(session.busy() || closing)return;
        String old=Native.disk(drive);int oldIndex=Native.diskIndex(drive);
        session.beginOperation(); applyPause();
        stateIo.execute(() -> {
            String result = Native.mountResult(drive, path, index);
            postUi(() -> {
                session.finishOperation();
                if (closing) return;
                if (result.isEmpty()) {
                    if(!old.isEmpty()){lastDisk[drive]=old;lastIndex[drive]=oldIndex;}
                    session.revision++;
                    String name=mediaNames.getOrDefault(path,new java.io.File(path).getName());
                    for(Library.Disk disk:gameDisks)if(disk.file.getAbsolutePath().equals(path)){name=disk.label(index);break;}
                    Toast.makeText(this,(drive==0?"软驱 A":"软驱 B")+(path.isEmpty()?" 已退盘":" 已装入 "+name),Toast.LENGTH_SHORT).show();
                }
                else {
                    String detail;
                    switch (result) {
                        case "Disk eject failed": detail = "退盘失败，磁盘仍在驱动器中"; break;
                        case "Disk already in other drive": detail = "这张盘已在另一软驱中，请先取出"; break;
                        case "Disk mount failed; drive empty": detail = "装盘失败，当前软驱为空，请重新装入"; break;
                        case "Game session has stopped": detail = "游玩会话已结束，请重新启动游戏"; break;
                        default: detail = "装盘失败，请检查磁盘格式与目标软驱";
                    }
                    dialog().setTitle("换盘未完成").setMessage(detail).setPositiveButton("知道了", null).show();
                }
                if (session.takePendingSave()) saveAutomatic();
                applyPause();
            });
        });
    }
    private void createSaveDisk() {
        if (session.busy() || closing) return;
        session.beginOperation(); applyPause();
        AlertDialog progress = dialog().setTitle("正在创建 1.2 MB 存档盘…").setCancelable(false).show();
        stateIo.execute(() -> {
            Library.Disk disk = null;
            GameLibrary.Game updated = null;
            String error = null;
            try {
                GameLibrary library = new GameLibrary(this, platform);
                String id = getIntent().getStringExtra("gameId");
                GameLibrary.Game game = library.find(id);
                if (game == null) throw new java.io.IOException("找不到本游戏记录");
                int number = 1;
                for (GameLibrary.GeneratedMedia item : game.generatedMedia.values()) if (item.role.equals("save")) ++number;
                disk = library.createSaveDisk(id, "存档盘 " + number);
                updated = library.find(id);
                if (updated == null) throw new java.io.IOException("存档盘已创建，游戏记录暂时无法读取");
            } catch (Exception exception) { error = exception.getMessage(); }
            Library.Disk created = disk;
            GameLibrary.Game current = updated;
            String failure = error;
            postUi(() -> {
                session.finishOperation();
                if (closing) { progress.dismiss(); return; }
                if (failure != null) dialog().setTitle("创建未完成").setMessage(failure).setPositiveButton("知道了", null).show();
                else {
                    gameDisks = current.media;
                    for (Library.Disk item : gameDisks) mediaNames.put(item.file.getAbsolutePath(), item.name);
                    dialog().setTitle(created.name + " · 装入位置").setItems(new String[]{"软驱 A", "软驱 B"},
                            (choose, drive) -> mountDisk(drive, created.file.getAbsolutePath(), 0)).setNegativeButton("保存到游戏库", null).show();
                }
                progress.dismiss();
                if (session.takePendingSave()) saveAutomatic();
                applyPause();
            });
        });
    }
    private void chooseDisk(int drive) {
        List<GameLibrary.Media> available = new ArrayList<>();
        String otherPath = Native.disk(1 - drive); int otherIndex = Native.diskIndex(1 - drive);
        String currentPath = Native.disk(drive); int currentIndex = Native.diskIndex(drive);
        for (Library.Disk disk : gameDisks) if (!GameLibrary.hardDisk(disk))
            for (int index = 0; index < disk.titles.size(); index++)
                if ((!disk.file.getAbsolutePath().equals(otherPath) || index != otherIndex)
                        && (!disk.file.getAbsolutePath().equals(currentPath) || index != currentIndex)) available.add(new GameLibrary.Media(disk, index));
        if (available.isEmpty() && currentPath.isEmpty()) { Toast.makeText(this, "没有可换入的其他软盘", Toast.LENGTH_LONG).show(); return; }
        String[] names = available.stream().map(m->m.label()+role(m.disk)).toArray(String[]::new);
        AlertDialog.Builder chooser=dialog().setTitle((drive==0?"软驱 A":"软驱 B")+" · 选择换入的磁盘").setItems(names, (dialog, item) -> {
            GameLibrary.Media selected = available.get(item);
            mountDisk(drive, selected.disk.file.getAbsolutePath(), selected.index);
        }).setNegativeButton("取消", null);
        if(!currentPath.isEmpty())chooser.setNeutralButton("取出当前盘",(d,w)->mountDisk(drive,"",0));
        chooser.show();
    }
    private void confirmExit() {
        dialog().setTitle("退出游戏？")
                .setMessage("退出时自动保存当前进度并提交磁盘写入，下次启动可选择从此处继续。")
                .setPositiveButton("退出", (dialog, which) -> stop()).setNegativeButton("继续游玩", null).show();
    }
    private void stop() { stop(true); }
    private void stop(boolean saveSession) {
        if (closing) return;
        cancelMouse();
        playTime.running(false, SystemClock.elapsedRealtime()); checkpointPlayTime();
        closing = true; handler.removeCallbacks(statusUpdate);
        handler.removeCallbacks(timeCheckpoint);
        if (nativeStarted) Native.pause(true);
        long revision = session.revision;
        Toast.makeText(this, "正在退出并提交磁盘写入…", Toast.LENGTH_SHORT).show();
        stateIo.execute(() -> {
            String error = null;
            if (saveSession && nativeStarted && session.needsSave(revision)) {
                try { stateSlots().save(StateSlots.AUTO); session.autoSavedRevision = revision; } catch (Exception exception) { error = exception.getMessage(); }
            }
            if (error != null) {
                String failure = error;
                postUi(() -> {
                    closing = false; session.userPaused = true; session.appliedPause = true;
                    if (session.resumed) postUi(statusUpdate);
                    dialog().setTitle("退出存档未完成").setMessage(failure)
                            .setPositiveButton("重试退出", (dialog, which) -> stop())
                            .setNeutralButton("退出但不保存", (dialog, which) -> stop(false))
                            .setNegativeButton("返回游戏", null).show();
                });
                return;
            }
            if (nativeStarted) Native.stop();
            String result = error;
            runOnUiThread(() -> { Intent data = new Intent(); if (result != null) data.putExtra("sessionError", result); setResult(RESULT_OK, data); finish(); });
        });
    }
    @Override public void onBackPressed() {
        if(physicalMouse!=null && physicalMouse.release())return;
        if (floatingTools.isExpanded()) floatingTools.collapse();
        else confirmExit();
    }
    @Override protected void onResume() {
        super.onResume(); session.resumed = true;
        handler.removeCallbacks(statusUpdate);
        if (nativeStarted && !closing) postUi(statusUpdate);
        handler.removeCallbacks(timeCheckpoint); handler.postDelayed(timeCheckpoint, 60000);
        requestFocus();
        applyPause();
    }
    private void requestFocus() {
        session.focusGranted = audio != null && audio.requestAudioFocus(audioFocus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }
    private void routeChanged() {
        handler.removeCallbacks(rebuildAudio);
        handler.postDelayed(rebuildAudio, 400);
    }
    @Override protected void onPause() {
        session.resumed = false; session.focusGranted = false; applyPause();
        if (memoryEditor != null) memoryEditor.cancelSearch();
        handler.removeCallbacks(statusUpdate); handler.removeCallbacks(timeCheckpoint);
        checkpointPlayTime();
        saveAutomatic();
        if (audio != null) audio.abandonAudioFocusRequest(audioFocus);
        super.onPause();
    }
    @Override public void onAudioFocusChange(int change) {
        session.focusGranted = change == AudioManager.AUDIOFOCUS_GAIN && session.resumed;
        if (session.focusGranted) routeChanged();
        applyPause();
    }
    @Override public void surfaceCreated(SurfaceHolder holder) { Native.surface(holder.getSurface()); }
    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) { Native.surface(holder.getSurface()); }
    @Override public void surfaceDestroyed(SurfaceHolder holder) { cancelMouse(); Native.surface(null); }
    @Override protected void onDestroy() {
        playTime.running(false, SystemClock.elapsedRealtime()); checkpointPlayTime();
        if (audio != null) audio.unregisterAudioDeviceCallback(audioDevices);
        unregisterReceiver(noisyAudio);
        destroyed = true;
        if (memoryEditor != null) memoryEditor.cancelSearch();
        handler.removeCallbacksAndMessages(null);
        boolean unexpected = !closing;
        closing = true;
        if (unexpected && startupQueued) retiringSession = stateIo.submit(() -> {
            String error = null;
            if (nativeStarted) {
                Native.pause(true);
                if (session.needsSave(session.revision))
                    try { stateSlots().save(StateSlots.AUTO); } catch (Exception failure) { error = failure.getMessage(); }
                Native.stop();
            }
            if (isFinishing()) android.os.Process.killProcess(android.os.Process.myPid());
            return error;
        });
        else retiringSession = stateIo.submit(() -> null);
        stateIo.shutdown();
        super.onDestroy();
        // Each player lives in its own process so native singleton state cannot leak into the next boot.
        if (!unexpected && isFinishing()) android.os.Process.killProcess(android.os.Process.myPid());
    }
    private int keyCode(KeyEvent event) {
        int code = event.getKeyCode();
        if (code >= KeyEvent.KEYCODE_A && code <= KeyEvent.KEYCODE_Z) return 'a' + code - KeyEvent.KEYCODE_A;
        if (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) return '0' + code - KeyEvent.KEYCODE_0;
        if (code >= KeyEvent.KEYCODE_F1 && code <= KeyEvent.KEYCODE_F12) return 282 + code - KeyEvent.KEYCODE_F1;
        if (code >= KeyEvent.KEYCODE_NUMPAD_0 && code <= KeyEvent.KEYCODE_NUMPAD_9) return 256 + code - KeyEvent.KEYCODE_NUMPAD_0;
        switch (code) {
            case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER: return 13;
            case KeyEvent.KEYCODE_SPACE: return 32;
            case KeyEvent.KEYCODE_ESCAPE: return 27;
            case KeyEvent.KEYCODE_DEL: return 8;
            case KeyEvent.KEYCODE_TAB: return 9;
            case KeyEvent.KEYCODE_DPAD_UP: return 273;
            case KeyEvent.KEYCODE_DPAD_DOWN: return 274;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return 275;
            case KeyEvent.KEYCODE_DPAD_LEFT: return 276;
            case KeyEvent.KEYCODE_SHIFT_LEFT: return 304;
            case KeyEvent.KEYCODE_SHIFT_RIGHT: return 303;
            case KeyEvent.KEYCODE_CTRL_LEFT: return 306;
            case KeyEvent.KEYCODE_CTRL_RIGHT: return 305;
            case KeyEvent.KEYCODE_ALT_LEFT: return 308;
            case KeyEvent.KEYCODE_ALT_RIGHT: return 307;
            case KeyEvent.KEYCODE_KANA: case KeyEvent.KEYCODE_SCROLL_LOCK: return 302;
            default: int character = event.getUnicodeChar(0); return character >= 33 && character <= 126 ? character : -1;
        }
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if(physicalMouse!=null && physicalMouse.key(event))return true;
        int code = keyCode(event);
        if (code >= 0 && nativeStarted && !closing && !session.appliedPause && !session.busy()) {
            if (event.getAction() == KeyEvent.ACTION_UP) Native.key(code, false);
            else if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) Native.key(code, true);
            return true;
        }
        return super.dispatchKeyEvent(event);
    }
}
