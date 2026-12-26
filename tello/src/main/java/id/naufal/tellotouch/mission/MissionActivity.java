package id.naufal.tellotouch.mission;

import id.skom.drone.share.ShareDialog;
import id.skom.drone.share.ShareLink;
import id.skom.drone.share.ShareOverlay;
import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.location.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.view.*;
import android.widget.*;
import id.naufal.tellotouch.R;
import id.naufal.tellotouch.video.SurfaceFrames;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.*;

/** Mission workspace inside Tello Touch. The original manual controller hands
 * off while grounded; only this module owns UDP during a mission. */
public final class MissionActivity extends Activity {
    private static final int BG=0xff0a101a,CARD=0xff111c2b,KEY=0xff1a2940,LINE=0xff26364d,INK=0xffeaf1f8,MUTED=0xff8fa3b8,GREEN=0xff55d9ed,MINT=0xff79ddbd,AMBER=0xffffc56f,RED=0xffe5555f; // SKOM DRONE palette; GREEN = cyan accent
    private static final int EXPORT=71,IMPORT_MAP=72,EXPORT_PLAN=73;
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final Handler main=new Handler(Looper.getMainLooper());
    private final SurfaceFrames copies=new SurfaceFrames();
    private final ArrayList<Mission.Point> manualPoints=new ArrayList<>();
    private FlightService service;
    private boolean bound,resumed,building;
    private int tab;
    private LinearLayout root,nav;
    private FrameLayout pages,videoFrame;
    private final ArrayList<View> panels=new ArrayList<>();
    private final ArrayList<Button> tabs=new ArrayList<>();
    private TextView connection,modeLabel,planInfo,planNote,flightState,videoInfo,telemetry,poseLabel,sessionInfo,mapInfo,eventLog;
    private Button connect,start,pause,land,record,photo,export,mapToggle;
    private RouteView route,flightRoute;
    private CloudView cloud;
    private MapData map;
    private SurfaceView preview;
    private Surface surface;
    private Spinner template,height,speed,returnMode,scanMode;
    private EditText width,depth,spacing,straightHeight,squareHeight,squareEvery;private Spinner squareTurn,squareCamera;private LinearLayout squareRow;
    private TextView widthTitle,depthTitle,scanInfo;
    private LinearLayout depthRow,spacingRow,manualTools,heightRow,straightRow,scanRow;
    private Button scanConnect,scanSend,scanFinish,phoneConnect,phoneAllow;
    private EditText phoneServer,phoneToken;
    private TextView phoneInfo;
    /** Separate copier: live scan frames never compete with mission photos for the same PixelCopy slot. */
    private final SurfaceFrames scanCopies=new SurfaceFrames();
    private static final int TEMPLATE_STRAIGHT=3,TEMPLATE_SCAN=4,TEMPLATE_SQUARE=5;
    private final Runnable scanPump=new Runnable(){public void run(){pumpScanFrame();main.postDelayed(this,40);}};
    private File pendingExport;
    private byte[] pendingPlan;
    private Button share;
    /** The live camera for people far away. It only reads the picture on this screen. */
    private final ShareLink.Source shareSource=new ShareLink.Source(){
        private MissionVideo video(){return service==null?null:service.video;}
        @Override public Surface surface(){return surface;}
        @Override public int width(){return video()==null?960:video().width();}
        @Override public int height(){return video()==null?720:video().height();}
        @Override public long frame(){return video()==null?0:video().frames();}
        @Override public long age(){return video()==null?Long.MAX_VALUE:video().age();}
        @Override public void state(org.json.JSONObject out)throws org.json.JSONException{
            FlightService s=service;if(s==null)return;Telemetry t=s.telemetry;
            out.put("airborne",s.airborne).put("mode",s.phone.flying()?"flown by phone":s.running?"on a mission":"flown by hand");
            if(s.video!=null)out.put("fps",s.video.fps());if(t!=null&&t.fresh(TelloClient.now()))out.put("battery",t.battery).put("height",t.heightCm);
        }
        @Override public void area(View overlay,android.graphics.RectF out){int[] at=new int[2],from=new int[2];preview.getLocationInWindow(at);overlay.getLocationInWindow(from);out.set(at[0]-from[0],at[1]-from[1],at[0]-from[0]+preview.getWidth(),at[1]-from[1]+preview.getHeight());}
    };
    private int renderedLog;
    private SatelliteState satelliteState;
    private ImageryTiles imagery;
    private SatelliteView satellite,flightSatellite;
    private SatelliteView fullSatellite;
    private TextView fullSatelliteInfo,fullSatelliteCredits;
    private FrameLayout planMap,flightMap;
    private TextView satelliteInfo,satelliteCredits,flightCredits;
    private Button layerGrid,layerSatellite,homeButton,pointButton,bearingButton;
    private LocationManager locations;
    private LocationListener locationListener;
    private String creditKey="",creditCache="";
    private final Runnable locationTimeout=()->{stopLocation();toast("Lokasi HP belum didapat. Masukkan koordinat atau geser peta.");};
    private final ServiceConnection binding=new ServiceConnection(){
        @Override public void onServiceConnected(ComponentName name,IBinder binder){service=((FlightService.LocalBinder)binder).service();service.listener=MissionActivity.this::render;service.surface(surface);photoSource();route.plan(service.plan);flightRoute.plan(service.plan);satellite.plan(service.plan);flightSatellite.plan(service.plan);render();}
        @Override public void onServiceDisconnected(ComponentName name){service=null;render();}
    };
    @Override public void onCreate(Bundle state){super.onCreate(state);getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);satelliteState=new SatelliteState(this);imagery=new ImageryTiles();imagery.listen(this::updateSatelliteUi);locations=(LocationManager)getSystemService(LOCATION_SERVICE);manualPoints.add(new Mission.Point(0,0));buildUi();restoreMap();}
    @Override protected void onStart(){super.onStart();bound=bindService(new Intent(this,FlightService.class),binding,BIND_AUTO_CREATE);}
    @Override protected void onResume(){super.onResume();resumed=true;ShareLink.get(this).show(shareSource);photoSource();main.removeCallbacks(scanPump);main.post(scanPump);}
    @Override protected void onPause(){resumed=false;ShareLink.get(this).hide(shareSource);main.removeCallbacks(scanPump);stopLocation();if(service!=null)service.background();copies.invalidate();scanCopies.invalidate();satelliteState.save();super.onPause();}
    @Override protected void onStop(){if(service!=null){service.listener=null;service.photoSource=null;}if(bound){unbindService(binding);bound=false;}service=null;super.onStop();}
    @Override protected void onDestroy(){stopLocation();imagery.close();copies.close();scanCopies.close();io.shutdown();super.onDestroy();}
    @Override public void onConfigurationChanged(Configuration value){super.onConfigurationChanged(value);if(service!=null&&service.running)service.pause();copies.invalidate();buildUi();if(service!=null){route.plan(service.plan);flightRoute.plan(service.plan);satellite.plan(service.plan);flightSatellite.plan(service.plan);photoSource();render();}if(map!=null)cloud.data(map);}
    private int d(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private GradientDrawable shape(int color,int radius){GradientDrawable b=new GradientDrawable();b.setColor(color);b.setCornerRadius(d(radius));return b;}
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private TextView text(String s,int size,int color,boolean bold){TextView v=new TextView(this);v.setText(s);v.setTextSize(size);v.setTextColor(color);if(bold)v.setTypeface(Typeface.DEFAULT,Typeface.BOLD);return v;}
    private void gap(LinearLayout parent,int h){parent.addView(new View(this),new LinearLayout.LayoutParams(1,d(h)));}
    private Button button(String title,int color,Runnable action){Button b=new Button(this);b.setText(title);b.setAllCaps(false);b.setTextSize(12);b.setTypeface(Typeface.DEFAULT,Typeface.BOLD);b.setTextColor(color==GREEN||color==RED?BG:INK);GradientDrawable fill=shape(color==CARD?KEY:color,12);if(color==CARD)fill.setStroke(1,LINE);b.setBackground(fill);b.setStateListAnimator(null);b.setMinHeight(d(46));b.setMinimumHeight(d(46));b.setPadding(d(8),0,d(8),0);b.setOnClickListener(v->action.run());LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,d(46));p.topMargin=d(7);b.setLayoutParams(p);return b;}
    private void weighted(LinearLayout parent,View child,int h){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(0,d(h),1);p.setMargins(d(3),d(3),d(3),d(3));parent.addView(child,p);}
    private LinearLayout card(LinearLayout page,String kicker,String title){LinearLayout c=column();c.setPadding(d(16),d(15),d(16),d(16));GradientDrawable bg=shape(CARD,18);bg.setStroke(1,LINE);c.setBackground(bg);LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=d(12);page.addView(c,p);TextView k=text(kicker,10,GREEN,true);k.setLetterSpacing(.12f);c.addView(k);gap(c,5);c.addView(text(title,19,INK,true));gap(c,10);return c;}
    private ScrollView scrollPage(){ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);LinearLayout page=column();page.setPadding(d(14),d(12),d(14),d(16));scroll.addView(page);return scroll;}
    private LinearLayout content(ScrollView scroll){return (LinearLayout)scroll.getChildAt(0);}
    private Spinner choice(String[] labels,int selection){Spinner s=new Spinner(this);s.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,labels));s.setSelection(selection);s.setLayoutParams(new LinearLayout.LayoutParams(-1,d(48)));return s;}
    private void addPanel(View view){panels.add(view);pages.addView(view,new FrameLayout.LayoutParams(-1,-1));}
    private EditText number(String initial){EditText v=new EditText(this);v.setSingleLine();v.setText(initial);v.setTextSize(16);v.setTextColor(INK);v.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);v.setLayoutParams(new LinearLayout.LayoutParams(-1,d(48)));return v;}
    private double value(EditText v){return Double.parseDouble(v.getText().toString().trim().replace(',','.'));}
    private void applyPlan(){
        if(service==null)return;if(service.running||service.airborne){toast("Mendarat sebelum mengubah rute.");return;}
        try{int altitude=new int[]{100,120,150,200}[height.getSelectedItemPosition()],velocity=new int[]{10,20,30,40}[speed.getSelectedItemPosition()];Mission next;
            switch(template.getSelectedItemPosition()){case 1:next=Mission.orbit(value(width),altitude,velocity);break;case 2:next=Mission.custom(manualPoints,altitude,velocity);break;
                case TEMPLATE_STRAIGHT:next=Mission.straight(value(width),(int)Math.round(value(straightHeight)*100),velocity,returnMode.getSelectedItemPosition()==1);break;
                case TEMPLATE_SQUARE:next=Mission.square(value(width),value(depth),(int)Math.round(value(squareHeight)*100),velocity,squareTurn.getSelectedItemPosition()==0,squareCamera.getSelectedItemPosition()==1,value(squareEvery));break;
                case TEMPLATE_SCAN:next=Mission.scan(Mission.ScanMode.of(scanMode.getSelectedItemPosition()),value(width),altitude,velocity);break;
                default:next=Mission.grid(value(width),value(depth),value(spacing),altitude,velocity);}
            service.setPlan(next);route.plan(next);flightRoute.plan(next);satellite.plan(next);flightSatellite.plan(next);if(fullSatellite!=null)fullSatellite.plan(next);planNote.setText("Rute diperbarui. Coba simulasi sebelum mode Langsung.");
        }catch(IllegalArgumentException error){planNote.setText(error.getMessage());toast(error.getMessage());}
    }
    /**
     * Memuat kerangka antarmuka Misi & Pemetaan dari res/layout/activity_mission.xml
     * (header 4 tab, kontainer halaman misi, dan bilah aksi Mulai/Jeda/Land), lalu mengisi 4 halaman misi.
     */
    private void buildUi(){
        building=true;panels.clear();tabs.clear();
        setContentView(R.layout.activity_mission);
        root=findViewById(R.id.mission_root);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        root.setOnApplyWindowInsetsListener((v,insets)->{if(Build.VERSION.SDK_INT>=30){android.graphics.Insets p=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());v.setPadding(p.left,p.top,p.right,p.bottom);}else v.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());return insets;});
        TextView back=findViewById(R.id.mission_back);back.setOnClickListener(v->leave());
        TextView title=findViewById(R.id.mission_brand_title);
        android.text.SpannableString name=new android.text.SpannableString("SKOM DRONE");name.setSpan(new android.text.style.ForegroundColorSpan(GREEN),5,10,0);title.setText(name);
        nav=findViewById(R.id.mission_nav);
        int[] tabIds={R.id.mission_tab_plan,R.id.mission_tab_flight,R.id.mission_tab_map,R.id.mission_tab_research};
        for(int n=0;n<tabIds.length;n++){final int index=n;Button b=findViewById(tabIds[n]);b.setOnClickListener(v->selectTab(index));tabs.add(b);}
        modeLabel=findViewById(R.id.mission_mode_label);modeLabel.setOnClickListener(v->chooseMode());
        pages=findViewById(R.id.mission_pages);
        buildPlan();buildFlight();buildResults();buildResearch();
        LinearLayout actions=findViewById(R.id.mission_actions);GradientDrawable bar=shape(0xff0d1624,0);bar.setStroke(1,LINE);actions.setBackground(bar);
        connection=findViewById(R.id.mission_connection);
        start=findViewById(R.id.mission_start);start.setOnClickListener(v->startMission());
        pause=findViewById(R.id.mission_pause);pause.setOnClickListener(v->{if(service!=null){if(service.paused)service.resume();else service.pause();}});
        land=findViewById(R.id.mission_land);land.setOnClickListener(v->{if(service!=null)service.landNow("Landing diminta pengguna");});
        id.skom.drone.share.HaloType.apply(root);building=false;selectTab(tab);updateSatelliteUi();render();
    }
    /** Two columns: a fixed left column (map / camera) and a scrolling right column (controls). */
    private LinearLayout[] split(float leftWeight){
        LinearLayout row=row();row.setGravity(Gravity.TOP);row.setPadding(d(12),d(6),d(12),d(6));
        LinearLayout left=column();row.addView(left,new LinearLayout.LayoutParams(0,-1,leftWeight));
        ScrollView scroll=scrollPage();LinearLayout right=content(scroll);right.setPadding(d(10),0,0,d(8));row.addView(scroll,new LinearLayout.LayoutParams(0,-1,1));
        addPanel(row);return new LinearLayout[]{left,right};
    }
    /** Left-column card that fills the height: kicker line (with optional tools) then content with weight 1. */
    private LinearLayout fillCard(LinearLayout parent,String kicker,LinearLayout headTools){
        LinearLayout c=column();c.setPadding(d(10),d(8),d(10),d(8));GradientDrawable bg=shape(CARD,18);bg.setStroke(1,LINE);c.setBackground(bg);parent.addView(c,new LinearLayout.LayoutParams(-1,-1));
        LinearLayout head=row();TextView k=text(kicker,10,GREEN,true);k.setLetterSpacing(.12f);head.addView(k,new LinearLayout.LayoutParams(0,-2,1));if(headTools!=null)head.addView(headTools);c.addView(head,new LinearLayout.LayoutParams(-1,d(38)));
        return c;
    }
    private Button chipButton(String title,Runnable action){Button b=button(title,CARD,action);b.setTextSize(11);b.setMinHeight(d(34));b.setMinimumHeight(d(34));b.setPadding(d(12),0,d(12),0);return b;}
    private Button mapButton(String title,Runnable action){Button b=button(title,CARD,action);b.setTextSize(16);b.setPadding(0,0,0,0);GradientDrawable g=shape(0xe60a101a,10);g.setStroke(1,LINE);b.setBackground(g);return b;}
    private void buildPlan(){
        LinearLayout[] cols=split(1.45f);LinearLayout left=cols[0],page=cols[1];
        LinearLayout tools=row();layerSatellite=chipButton("Satelit",()->layer(true));layerGrid=chipButton("Grid",()->layer(false));Button full=chipButton("⛶ Layar penuh",this::fullMap);full.setText("Layar penuh");
        for(Button b:new Button[]{layerSatellite,layerGrid,full}){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-2,d(34));p.setMargins(d(4),0,0,0);tools.addView(b,p);}
        LinearLayout mapCard=fillCard(left,"01 / RENCANA & PETA",tools);
        planMap=new FrameLayout(this);GradientDrawable mapBg=shape(0xff070c14,14);mapBg.setStroke(1,LINE);planMap.setBackground(mapBg);planMap.setClipToOutline(true);
        LinearLayout.LayoutParams mapParams=new LinearLayout.LayoutParams(-1,0,1);mapParams.topMargin=d(4);mapCard.addView(planMap,mapParams);
        route=new RouteView(this);planMap.addView(route,new FrameLayout.LayoutParams(-1,-1));
        satellite=new SatelliteView(this,satelliteState,imagery,satelliteListener());planMap.addView(satellite,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout zoom=column();zoom.addView(mapButton("+",()->satellite.zoom(1)),new LinearLayout.LayoutParams(d(38),d(38)));gap(zoom,6);zoom.addView(mapButton("−",()->satellite.zoom(-1)),new LinearLayout.LayoutParams(d(38),d(38)));gap(zoom,6);
        zoom.addView(mapButton("◎",()->{if(!satelliteState.hasHome)toast("Tentukan H dahulu.");else satellite.focus();}),new LinearLayout.LayoutParams(d(38),d(38)));
        FrameLayout.LayoutParams zoomParams=new FrameLayout.LayoutParams(-2,-2,Gravity.END|Gravity.CENTER_VERTICAL);zoomParams.setMargins(0,0,d(10),0);planMap.addView(zoom,zoomParams);
        satelliteCredits=text("World Imagery · "+ImageryTiles.SOURCE,9,MUTED,false);satelliteCredits.setSingleLine(true);satelliteCredits.setEllipsize(android.text.TextUtils.TruncateAt.END);satelliteCredits.setPadding(0,d(4),0,0);satelliteCredits.setOnClickListener(v->openImagerySource());mapCard.addView(satelliteCredits);

        LinearLayout setup=card(page,"02 / RENCANA PENERBANGAN","Pola dan ukuran");
        LinearLayout summary=column();summary.setPadding(d(12),d(10),d(12),d(10));summary.setBackground(shape(KEY,12));
        planInfo=text("",14,GREEN,true);summary.addView(planInfo);planNote=text("",11,AMBER,false);summary.addView(planNote);setup.addView(summary);gap(setup,10);
        setup.addView(text("Pola misi",12,MUTED,true));
        template=choice(new String[]{"Sisir area · patroli/foto","Orbit objek · rekonstruksi 3D","Titik manual · ketuk rute","Lurus & kembali · jarak dan tinggi custom","Scan 3D · diproses laptop","Persegi · pemetaan keliling"},0);setup.addView(template);
        widthTitle=text("Lebar area (meter)",12,MUTED,true);setup.addView(widthTitle);width=number("4");setup.addView(width);
        depthRow=column();depthTitle=text("Panjang area (meter)",12,MUTED,true);depthRow.addView(depthTitle);depth=number("4");depthRow.addView(depth);setup.addView(depthRow);
        spacingRow=column();spacingRow.addView(text("Jarak jalur (meter)",12,MUTED,true));spacing=number("1");spacingRow.addView(spacing);setup.addView(spacingRow);
        heightRow=column();heightRow.addView(text("Ketinggian target",12,MUTED,true));height=choice(new String[]{"1,0 meter","1,2 meter","1,5 meter","2,0 meter"},1);heightRow.addView(height);setup.addView(heightRow);
        straightRow=column();straightRow.addView(text("Ketinggian terbang (meter, 1–5)",12,MUTED,true));straightHeight=number("1.5");straightRow.addView(straightHeight);
        straightRow.addView(text("Cara kembali ke H",12,MUTED,true));returnMode=choice(new String[]{"Mundur di jalur yang sama · paling akurat","Putar balik · kamera menghadap Anda"},0);straightRow.addView(returnMode);
        straightRow.addView(text("Drone lurus ke depan (+Y), foto di ujung, kembali ke titik lepas landas H, lalu mendarat. Berdirilah di dekat H. Batas 30 m menjaga sinyal Wi-Fi Tello.",11,MUTED,false));
        straightRow.setVisibility(View.GONE);setup.addView(straightRow);
        scanRow=column();scanRow.addView(text("Mode scan 3D",12,MUTED,true));scanMode=choice(new String[]{"Cepat · 12 titik, 5 fps ke laptop","Seimbang · 18 titik, 8 fps","Ultra · 2 lingkar × 24 titik, 10 fps, kualitas penuh"},1);scanRow.addView(scanMode);
        scanRow.addView(text("Letakkan drone menghadap objek pada jarak di atas. Drone mengitari objek sambil kamera tetap menghadap objek, lalu kembali ke H. Sambungkan laptop di tab Terbang (kartu Scan 3D).",11,MUTED,false));
        scanRow.setVisibility(View.GONE);setup.addView(scanRow);
        squareRow=column();squareRow.addView(text("Ketinggian terbang (meter, 1–5)",12,MUTED,true));squareHeight=number("2");squareRow.addView(squareHeight);
        squareRow.addView(text("Arah belok",12,MUTED,true));squareTurn=choice(new String[]{"Ke kanan","Ke kiri"},0);squareRow.addView(squareTurn);
        squareRow.addView(text("Cara menyusuri sisi",12,MUTED,true));squareCamera=choice(new String[]{"Geser tanpa putar · paling akurat","Belok 90° di tiap sudut · kamera searah terbang"},0);squareRow.addView(squareCamera);
        squareRow.addView(text("Foto tiap (meter, 0,5–5)",12,MUTED,true));squareEvery=number("1");squareRow.addView(squareEvery);
        squareRow.addView(text("H di salah satu sudut, hidung drone ke +Y. Drone menyusuri keliling persegi, foto di tiap sudut dan tiap jarak di atas, lalu kembali ke H dan mendarat. Sisi 1–20 m, sudut terjauh maks 30 m dari H. Bila drone hanyut saat diam (permukaan tidak terbaca), misi berhenti dan drone mendarat.",11,MUTED,false));
        squareRow.setVisibility(View.GONE);setup.addView(squareRow);
        setup.addView(text("Kecepatan perintah",12,MUTED,true));speed=choice(new String[]{"10 cm/detik","20 cm/detik","30 cm/detik","40 cm/detik"},2);setup.addView(speed);
        manualTools=row();weighted(manualTools,button("Urungkan titik",CARD,()->{if(manualPoints.size()>1){manualPoints.remove(manualPoints.size()-1);applyPlan();}}),44);weighted(manualTools,button("Reset",CARD,()->{manualPoints.clear();manualPoints.add(new Mission.Point(0,0));applyPlan();}),44);setup.addView(manualTools);
        setup.addView(button("✓  Terapkan rute",GREEN,this::applyPlan));setup.addView(button("Simpan rencana JSON",CARD,this::exportPlan));
        template.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){public void onNothingSelected(AdapterView<?> a){}public void onItemSelected(AdapterView<?> a,View v,int position,long id){widthTitle.setText(position==1?"Radius orbit (meter)":position==TEMPLATE_STRAIGHT?"Jarak lurus (meter, 1–30)":position==TEMPLATE_SCAN?"Jarak drone ke objek (meter, 1–3)":position==TEMPLATE_SQUARE?"Panjang sisi ke depan (meter, 1–20)":"Lebar area (meter)");depthTitle.setText(position==TEMPLATE_SQUARE?"Lebar sisi ke samping (meter, 1–20)":"Panjang area (meter)");width.setVisibility(position==2?View.GONE:View.VISIBLE);widthTitle.setVisibility(position==2?View.GONE:View.VISIBLE);depthRow.setVisibility(position==0||position==TEMPLATE_SQUARE?View.VISIBLE:View.GONE);spacingRow.setVisibility(position==0?View.VISIBLE:View.GONE);manualTools.setVisibility(position==2?View.VISIBLE:View.GONE);
                heightRow.setVisibility(position==TEMPLATE_STRAIGHT||position==TEMPLATE_SQUARE?View.GONE:View.VISIBLE);squareRow.setVisibility(position==TEMPLATE_SQUARE?View.VISIBLE:View.GONE);straightRow.setVisibility(position==TEMPLATE_STRAIGHT?View.VISIBLE:View.GONE);scanRow.setVisibility(position==TEMPLATE_SCAN?View.VISIBLE:View.GONE);
                if(position==1||position==TEMPLATE_SCAN)width.setText("2");else if(position==0)width.setText("4");else if(position==TEMPLATE_STRAIGHT)width.setText("10");else if(position==TEMPLATE_SQUARE){width.setText("5");depth.setText("5");}route.editor=position==2?point->{if(service!=null&&!service.running&&!service.airborne){manualPoints.add(point);applyPlan();}}:null;route.invalidate();}});

        LinearLayout anchor=card(page,"03 / TITIK AWAL","H dan arah depan (+Y)");
        satelliteInfo=text("Tentukan lokasi dan H untuk menaruh rute.",11,AMBER,false);anchor.addView(satelliteInfo);
        LinearLayout anchors=row();homeButton=button("Atur H",CARD,()->{if(editMap()){satellite.edit(SatelliteView.Edit.HOME);updateSatelliteUi();toast("Ketuk lokasi lepas landas pada peta.");}});pointButton=button("Tambah titik",GREEN,()->{if(editMap()){if(!satelliteState.hasHome){toast("Tentukan H dan arah dahulu.");return;}satellite.edit(SatelliteView.Edit.POINT);updateSatelliteUi();toast("Ketuk titik dalam area kecil di dekat H.");}});weighted(anchors,homeButton,44);weighted(anchors,pointButton,44);anchor.addView(anchors);
        LinearLayout locate=row();weighted(locate,button("Lokasi HP",CARD,this::phoneLocation),44);weighted(locate,button("Koordinat",CARD,this::coordinates),44);anchor.addView(locate);
        bearingButton=button("Arah depan · 0° dari utara",CARD,this::bearing);anchor.addView(bearingButton);
        anchor.addView(text("Letakkan drone di H dan arahkan hidung ke +Y sebelum mulai. Rancangan lokal, bukan navigasi GPS Tello: posisi di peta berasal dari perintah. Muat citra dengan internet sebelum memakai Wi-Fi Tello.",11,MUTED,false));
        anchor.addView(button("Kembali ke kontrol manual",CARD,this::leave));
    }
    private void buildFlight(){
        LinearLayout[] cols=split(1.3f);LinearLayout left=cols[0],page=cols[1];
        LinearLayout live=fillCard(left,"VIDEO LANGSUNG · KAMERA DEPAN",null);videoFrame=new FrameLayout(this);GradientDrawable vf=shape(0xff03080c,14);videoFrame.setBackground(vf);videoFrame.setClipToOutline(true);
        live.addView(videoFrame,new LinearLayout.LayoutParams(-1,0,1));
        preview=new SurfaceView(this);videoFrame.addView(preview,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));
        videoFrame.addView(new ShareOverlay(this,8),new FrameLayout.LayoutParams(-1,-1));
        videoFrame.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->resizeVideo());
        preview.getHolder().addCallback(new SurfaceHolder.Callback(){public void surfaceCreated(SurfaceHolder holder){surface=holder.getSurface();if(service!=null)service.surface(surface);photoSource();}public void surfaceChanged(SurfaceHolder holder,int format,int w,int h){surface=holder.getSurface();resizeVideo();photoSource();}public void surfaceDestroyed(SurfaceHolder holder){if(surface==holder.getSurface()){surface=null;if(service!=null){service.surface(null);if(!service.simulation&&service.running)service.pause();}}}});
        telemetry=text("BAT —   TINGGI —   WAKTU —",12,GREEN,true);telemetry.setPadding(d(12),d(6),d(12),d(6));telemetry.setBackground(shape(0xd90d1624,14));
        FrameLayout.LayoutParams tp=new FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);tp.bottomMargin=d(10);videoFrame.addView(telemetry,tp);
        LinearLayout media=row();photo=button("Foto sesi",CARD,()->{if(service!=null)service.capture(null);});record=button("● Rekam MP4",RED,()->{if(service!=null)service.recordManual();});share=button("Bagikan",CARD,()->{if(service==null)return;if(service.simulation&&!ShareLink.get(this).sharing()){toast("Simulasi tidak punya kamera. Pilih mode Langsung dulu.");return;}ShareDialog.open(this,"tello");});weighted(media,photo,42);weighted(media,record,42);weighted(media,share,42);live.addView(media);

        LinearLayout status=card(page,"01 / STATUS","Tello dan misi");
        flightState=text("",13,INK,true);status.addView(flightState);videoInfo=text("SIMULASI tidak menghasilkan gambar kamera drone",11,MUTED,false);status.addView(videoInfo);
        LinearLayout buttons=row();weighted(buttons,button("Wi-Fi HP",CARD,()->{if(canOpenFiles())startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));}),44);connect=button("Hubungkan",GREEN,this::connect);weighted(buttons,connect,44);status.addView(buttons);
        status.addView(text("Pilih TELLO-xxxx pada Wi-Fi HP dan tetap terhubung walau tanpa internet. Tutup pengendali Tello lain. Foto sesi diambil dari video asli, tanpa kotak AI atau HUD.",11,MUTED,false));
        buildPhone(page);
        LinearLayout follow=card(page,"03 / POSISI PERINTAH","Perkiraan sepanjang rute");flightMap=new FrameLayout(this);follow.addView(flightMap,new LinearLayout.LayoutParams(-1,d(220)));flightRoute=new RouteView(this);flightMap.addView(flightRoute,new FrameLayout.LayoutParams(-1,-1));flightSatellite=new SatelliteView(this,satelliteState,imagery,satelliteListener());flightMap.addView(flightSatellite,new FrameLayout.LayoutParams(-1,-1));flightCredits=text("World Imagery · "+ImageryTiles.SOURCE,9,MUTED,false);flightCredits.setOnClickListener(v->openImagerySource());follow.addView(flightCredits);poseLabel=text("Belum terbang",11,MUTED,false);follow.addView(poseLabel);
        LinearLayout scanCard=card(page,"04 / SCAN 3D LAPTOP","Peta 3D tumbuh langsung di laptop");
        scanCard.addView(text("1. Sambungkan HP ke laptop dengan kabel USB (USB debugging aktif).\n2. Di laptop jalankan tools\\scan3d\\scan3d.ps1. Halaman peta live terbuka otomatis.\n3. Tekan Sambungkan laptop, lalu Mulai misi Scan 3D. Frame dikirim selama misi.",11,MUTED,false));
        LinearLayout scanButtons=row();scanConnect=button("Sambungkan laptop",GREEN,this::toggleLaptop);weighted(scanButtons,scanConnect,44);
        scanSend=button("Kirim: OFF",CARD,()->{if(service!=null){service.scan.sending(!service.scan.sending());render();}});weighted(scanButtons,scanSend,44);scanCard.addView(scanButtons);
        scanFinish=button("Buat model akhir di laptop",CARD,()->{if(service!=null)service.scan.finish(this::postRender);});scanCard.addView(scanFinish);
        scanInfo=text("Laptop belum tersambung",11,MUTED,false);scanCard.addView(scanInfo);
        LinearLayout manual=card(page,"05 / UJI GERAK","Langkah pendek 20 cm");manual.addView(button("Lepas landas manual",CARD,()->confirmManual("takeoff")));
        LinearLayout r1=row();weighted(r1,button("← Kiri",CARD,()->confirmManual("left 20")),44);weighted(r1,button("↑ Maju",CARD,()->confirmManual("forward 20")),44);weighted(r1,button("Kanan →",CARD,()->confirmManual("right 20")),44);manual.addView(r1);
        LinearLayout r2=row();weighted(r2,button("↶ 15°",CARD,()->confirmManual("ccw 15")),44);weighted(r2,button("↓ Mundur",CARD,()->confirmManual("back 20")),44);weighted(r2,button("15° ↷",CARD,()->confirmManual("cw 15")),44);manual.addView(r2);
        LinearLayout r3=row();weighted(r3,button("Naik 20 cm",CARD,()->confirmManual("up 20")),44);weighted(r3,button("Turun 20 cm",CARD,()->confirmManual("down 20")),44);manual.addView(r3);
        manual.addView(text("Kontrol WASD, AI orang, suara, dan media Asli/AI tetap ada di layar kontrol manual. Kembali setelah mendarat.",11,MUTED,false));
        LinearLayout logs=card(page,"LOG SESI","Peristiwa terakhir");eventLog=text("Belum ada peristiwa",11,MUTED,false);logs.addView(eventLog);
    }
    /** Halo Drone: operator di lokasi menyambungkan server dan memberi izin untuk satu penerbangan lewat telepon. */
    private void buildPhone(LinearLayout page){
        SharedPreferences saved=getSharedPreferences("halo_drone",MODE_PRIVATE);
        LinearLayout c=card(page,"02 / TELEPON · HALO DRONE","Terbang lewat panggilan telepon");
        c.addView(text("Alamat server",12,MUTED,true));phoneServer=number(saved.getString("server",""));phoneServer.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);phoneServer.setHint("halo.contoh.com");phoneServer.setHintTextColor(MUTED);c.addView(phoneServer);
        c.addView(text("Token drone",12,MUTED,true));phoneToken=number(saved.getString("token",""));phoneToken.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);c.addView(phoneToken);
        LinearLayout buttons=row();phoneConnect=button("Sambungkan server",CARD,this::togglePhone);weighted(buttons,phoneConnect,44);phoneAllow=button("Izinkan",GREEN,this::allowPhone);weighted(buttons,phoneAllow,44);c.addView(buttons);
        phoneInfo=text("",12,INK,false);c.addView(phoneInfo);
        c.addView(text("Izin berlaku untuk satu penerbangan dan berakhir setiap kali drone mendarat. Tetap di tab ini dan awasi drone. Batas: tinggi 30–150 cm, 5 m dari titik awal, 1 m per langkah. Bila server diam 4 detik, drone mendarat sendiri.",11,MUTED,false));
    }
    private void togglePhone(){
        if(service==null)return;if(service.phone.wanted()){service.phoneDisconnect();render();return;}
        String url=PhoneLink.address(phoneServer.getText().toString()),token=phoneToken.getText().toString().trim();
        if(url==null){toast("Isi alamat server, misalnya halo.contoh.com");return;}if(token.length()<16){toast("Token drone minimal 16 karakter");return;}
        getSharedPreferences("halo_drone",MODE_PRIVATE).edit().putString("server",phoneServer.getText().toString().trim()).putString("token",token).apply();
        service.phoneConnect(url,token);render();
    }
    private void allowPhone(){
        if(service==null)return;if(service.phone.armed()){service.phone.revoke();render();return;}
        new AlertDialog.Builder(this).setTitle("Izinkan penerbangan lewat telepon?").setMessage("Penelepon bisa menerbangkan drone sampai mendarat. Pastikan area 6 meter di sekeliling drone kosong, dan tetap awasi. Tombol Land di aplikasi ini selalu bisa dipakai.")
            .setNegativeButton("Kembali",null).setPositiveButton("Izinkan",(dialog,which)->{if(service==null)return;String problem=service.phone.allow();if(problem!=null)toast(problem);render();}).show();
    }
    private void buildResults(){
        ScrollView scroll=scrollPage();LinearLayout page=content(scroll);LinearLayout data=card(page,"01 / DATASET","Bawa citra ke laptop");sessionInfo=text("Belum ada sesi citra Tello",13,INK,true);data.addView(sessionInfo);export=button("Ekspor dataset ZIP",GREEN,this::exportDataset);data.addView(export);
        data.addView(text("ZIP berisi foto, rencana, telemetri, log, dan klip MP4 jika tersedia. Rekonstruksi dijalankan di laptop dengan alat pendamping. Koordinat rencana tidak dipakai sebagai posisi kamera yang terukur.",12,MUTED,false));
        LinearLayout results=card(page,"02 / REKONSTRUKSI LAPTOP","Lihat hasil 2D / 3D");
        results.addView(button("Impor hasil .tmap",GREEN,()->{if(canOpenFiles())startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),IMPORT_MAP);}));
        LinearLayout tools=row();mapToggle=button("Tampilan 2D",CARD,()->{boolean top=!mapToggle.isSelected();mapToggle.setSelected(top);mapToggle.setText(top?"Tampilan 3D":"Tampilan 2D");cloud.topDown(top);});weighted(tools,mapToggle,44);weighted(tools,button("Cara proses",CARD,()->showWorkflow()),44);results.addView(tools);
        cloud=new CloudView(this);results.addView(cloud,new LinearLayout.LayoutParams(-1,d(330)));mapInfo=text("Belum ada rekonstruksi. Titik pada rencana tidak dianggap peta hasil kamera.",12,MUTED,false);results.addView(mapInfo);
        results.addView(text("Geser untuk memutar dan cubit untuk zoom. Mode2D adalah proyeksi titik rekonstruksi, bukan orthomosaic/georeferensi. Skala relatif sampai ada kalibrasi ukuran nyata.",11,MUTED,false));addPanel(scroll);
    }
    private void buildResearch(){
        ScrollView scroll=scrollPage();LinearLayout page=content(scroll);LinearLayout intro=card(page,"RISET /20 NOV2026","Dibangun untuk Tello biasa");
        intro.addView(text("Mission planner menggunakan Wi-Fi SDK Tello. Rute lokal berbeda dari peta citra. Komputasi rekonstruksi dijalankan pada laptop; drone tidak memperoleh GPS atau penghindar rintangan hanya dari aplikasi.",13,MUTED,false));
        String[][] sources={{"Tello SDK1.3","Perintah UDP, status8890, video11111. Tidak bergantung pada Mission Pad EDU.","https://dl-cdn.ryzerobotics.com/downloads/tello/20180910/Tello%20SDK%20Documentation%20EN_1.3.pdf"},{"TelloNO · MIT","Referensi Android MediaCodec. Kode pengendali/decoder TelloTouch milikmu tetap menjadi dasar manual dan video.","https://github.com/Monks103/TelloNO"},{"DJITelloPy · MIT","Referensi protokol, command flow, state, dan batas Tello/EDU.","https://github.com/damiafuentes/DJITelloPy"},{"TellORB / ORB-SLAM2","Bukti pendekatan pemetaan dari kamera tunggal. Stack ROS/C++ lama, bukan APK Android siap pakai.","https://github.com/yuxiangdai/TellORB"},{"tello-mapper · AGPL3","Referensi pemetaan live berbasis GPU dan model. Klaim README bukan pengujian kita; tidak dibundel atau dijalankan sebagai autopilot.","https://github.com/MichaelFowler1/tello-mapper"},{"COLMAP / Photo3D","Rekonstruksi multi-view di laptop. Model yang dihasilkan bergantung pada tekstur, overlap, gerak kamera, dan ketajaman citra.","https://colmap.github.io/tutorial.html"}};
        for(String[] s:sources){LinearLayout item=card(page,"SUMBER PRIMER",s[0]);item.addView(text(s[1],12,MUTED,false));item.addView(button("Buka sumber",CARD,()->{if(canOpenFiles())startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(s[2])));}));}
        LinearLayout limits=card(page,"BATAS PENGUJIAN","Prototipe mission planner");limits.addView(text("Build dan simulator harus diuji sebelum penerbangan. Simulator dan replay video tidak membuktikan drone fisik mengikuti rute. Tidak ada obstacle avoidance atau GPS return-to-home. Pause menunggu langkah berjalan selesai; Land dapat membatalkan misi. Foto asli dan permukaan bertekstur yang diam diperlukan untuk rekonstruksi.",12,MUTED,false));addPanel(scroll);
    }
    /** Mengganti tab aktif misi (0=Rencana, 1=Terbang, 2=Peta, 3=Riset). */
    private void selectTab(int index){if(building)return;if(service!=null&&!service.simulation&&(service.running||service.airborne)&&index!=1){toast("Tetap di Terbang selama drone aktif. Gunakan Land dahulu.");return;}tab=index;for(int n=0;n<panels.size();n++){panels.get(n).setVisibility(n==tab?View.VISIBLE:View.GONE);tabs.get(n).setBackground(n==tab?shape(KEY,11):null);tabs.get(n).setTextColor(n==tab?GREEN:MUTED);}photoSource();render();}
    private void chooseMode(){if(service==null)return;if(service.running||service.airborne||service.busy){toast("Mendarat sebelum mengganti mode.");return;}new AlertDialog.Builder(this).setTitle("Pilih mode").setItems(new String[]{"Simulasi · tanpa drone","Langsung · Tello biasa"},(dialog,index)->{service.mode(index==0);render();}).show();}
    private void connect(){if(service==null)return;if(service.simulation){toast("Ubah SIMULASI ke Langsung dahulu.");return;}if(service.connected){service.disconnect();return;}if(Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},18);toast("Setelah izin, tekan Hubungkan lagi.");return;}startForegroundService(new Intent(this,FlightService.class).setAction(FlightService.CONNECT));}
    /** Memulai eksekusi misi otomatis setelah pengecekan pra-terbang dan konfirmasi keselamatan. */
    private void startMission(){if(service==null)return;if(!service.simulation&&tab!=1){selectTab(1);toast("Tunggu kamera aktif, lalu tekan Mulai misi.");return;}String problem=service.preflight();if(problem!=null){toast(problem);return;}if(service.simulation){service.startMission();return;}Mission p=service.plan;
        String detail=p.name.startsWith("Persegi")?String.format(Locale.US,"Keliling persegi %.0f m pada %.1f m, %d foto, lalu kembali ke H dan mendarat. Area persegi dan 1 m di sekelilingnya harus kosong. Sensor posisi Tello butuh tanah bertekstur dan terang; di atas air, lantai polos/mengkilap atau pohon drone bisa hanyut. Bila hanyut, misi berhenti dan drone mendarat di tempat.",p.distanceMeters,p.altitudeCm/100.0,p.photos)
                :p.name.startsWith("Lurus")?String.format(Locale.US,"Lurus %.1f m ke depan pada %.1f m, lalu kembali ke H dan mendarat. Berdiri di dekat H; jalur lurus di depan harus kosong sampai %.1f m. Bila sinyal Wi-Fi hilang lebih dari 3 detik, drone mendarat di tempat.",p.distanceMeters/2,p.altitudeCm/100.0,p.distanceMeters/2+1)
                :p.scanMode!=null?"Objek harus tepat di depan hidung drone pada jarak scan. Drone mengitari objek dan kembali ke H. "+(service.scan.connected()?"Laptop tersambung: peta 3D tumbuh langsung.":"Laptop BELUM tersambung: hanya foto/MP4 disimpan."):"Drone akan lepas landas, mengambil foto, kembali menurut rencana lokal, dan mendarat.";
        new AlertDialog.Builder(this).setTitle("Mulai misi Tello?").setMessage(String.format(Locale.US,"%s · %.1f m · sekitar%d menit\n\nTitik awal H, hidung drone ke +Y. %s Periksa ruang bebas untuk seluruh rute. Tidak ada penghindar rintangan.",p.name,p.distanceMeters,(p.durationSeconds+59)/60,detail)+(satelliteState.hasHome?String.format(Locale.US,"\n\nReferensi peta manual: %.6f, %.6f · depan %.0f° dari utara. Citra dan koordinat ini bukan GPS drone.",satelliteState.homeLat,satelliteState.homeLon,satelliteState.bearing):""))
            .setNegativeButton("Kembali",null).setPositiveButton("Mulai & lepas landas",(dialog,which)->service.startMission()).show();
    }
    private void confirmManual(String command){if(service==null)return;if(command.equals("takeoff")&&!service.simulation)new AlertDialog.Builder(this).setTitle("Lepas landas manual?").setMessage("Periksa area di sekitar Tello. Gunakan Land untuk mendarat.").setNegativeButton("Kembali",null).setPositiveButton("Lepas landas",(dialog,which)->service.manual(command)).show();else service.manual(command);}
    private boolean canOpenFiles(){if(service!=null&&!service.simulation&&(service.airborne||service.running)){toast("Mendarat sebelum membuka berkas atau pengaturan.");return false;}return true;}
    private void photoSource(){if(service==null)return;service.photoSource=!resumed||tab!=1?null:result->{if(surface==null||!surface.isValid()||service==null||service.video==null){result.photo(null,0);return;}int w=service.video.width(),h=service.video.height();boolean accepted=copies.request(surface,w,h,(bitmap,error)->result.photo(bitmap,TelloClient.now()));if(!accepted)result.photo(null,0);};}
    private void postRender(){main.post(this::render);}
    private void toggleLaptop(){
        if(service==null)return;ScanLink scan=service.scan;
        if(scan.connected()||scan.connecting()){scan.disconnect();render();return;}
        Mission.ScanMode mode=service.plan.scanMode!=null?service.plan.scanMode:Mission.ScanMode.of(scanMode==null?1:scanMode.getSelectedItemPosition());
        scan.connect(mode,this::postRender);
    }
    /** Runs every 40 ms on the UI thread but does almost nothing: capture/encode/send happen on worker threads. */
    private void pumpScanFrame(){
        FlightService s=service;if(s==null||!resumed||tab!=1||surface==null||!surface.isValid()||s.video==null)return;
        ScanLink scan=s.scan;if(!scan.wantsFrame())return;
        if(TelloClient.now()-s.video.lastFrameAt()>500)return; // never resend a frozen picture
        int w=s.video.width(),h=s.video.height();float k=Math.min(1f,scan.mode().longSide/(float)Math.max(w,h));
        scanCopies.request(surface,Math.max(64,Math.round(w*k)),Math.max(64,Math.round(h*k)),(bitmap,error)->{if(bitmap!=null)scan.submit(bitmap,scanCopies::release);});
    }
    private void resizeVideo(){if(preview==null||videoFrame.getWidth()==0)return;int w=service!=null&&service.video!=null?service.video.width():960,h=service!=null&&service.video!=null?service.video.height():720;float ratio=w/(float)h;int width=videoFrame.getWidth(),height=videoFrame.getHeight();if(width/(float)height>ratio)width=Math.round(height*ratio);else height=Math.round(width/ratio);FrameLayout.LayoutParams old=(FrameLayout.LayoutParams)preview.getLayoutParams();if(old.width!=width||old.height!=height)preview.setLayoutParams(new FrameLayout.LayoutParams(width,height,Gravity.CENTER));}
    /** Memperbarui seluruh teks status, posisi peta, telemetri, dan tombol dari FlightService. */
    private void render(){
        if(start==null)return;FlightService s=service;modeLabel.setText(s==null||s.simulation?"SIMULASI  ▾":"LANGSUNG  ▾");modeLabel.setTextColor(s==null||s.simulation?AMBER:GREEN);connection.setText(s==null?"Simulator offline · belum terhubung":s.status);
        if(s==null)return;Mission p=s.plan;planInfo.setText(String.format(Locale.US,"%.1f m  ·  %d foto  ·  ~%d menit",p.distanceMeters,p.photos,(p.durationSeconds+59)/60));
        route.pose(s.x,s.y,s.heading,s.running||s.airborne,s.simulation);flightRoute.pose(s.x,s.y,s.heading,s.running||s.airborne,s.simulation);
        satellite.pose(s.x,s.y,s.heading,s.running||s.airborne,s.simulation);flightSatellite.pose(s.x,s.y,s.heading,s.running||s.airborne,s.simulation);if(s.running||s.airborne){satellite.edit(SatelliteView.Edit.PAN);flightSatellite.edit(SatelliteView.Edit.PAN);}updateSatelliteUi();
        flightState.setText(s.missionStatus);poseLabel.setText(String.format(Locale.US,"X %.2f m   Y %.2f m   arah %.0f°\n%s",s.x,s.y,s.heading,s.simulation?"SIMULASI · bukan posisi drone asli":"Perkiraan perintah; bukan GPS/SLAM"));
        boolean fresh=s.telemetry!=null&&s.telemetry.fresh(TelloClient.now());telemetry.setText(s.simulation?"SIMULASI · telemetri drone tidak digunakan":fresh?String.format(Locale.US,"BAT%d%%   TINGGI%d cm   WAKTU%d s",s.telemetry.battery,s.telemetry.heightCm,s.telemetry.flightSeconds):"BAT —   TINGGI —   WAKTU — · menunggu data baru");
        videoInfo.setText(s.simulation?"SIMULASI · tidak ada video drone":s.video==null?s.videoStatus:s.video.status()+" · "+s.video.fps()+" fps");
        start.setEnabled(!s.running&&!s.airborne&&!s.busy);start.setAlpha(start.isEnabled()?1:.45f);pause.setEnabled(s.running);pause.setText(s.paused?"Lanjut":"Jeda");land.setEnabled(s.running||s.airborne||s.connected);connect.setText(s.connecting?"Menyiapkan…":s.connected?"Putus koneksi":"Hubungkan");connect.setEnabled(!s.running&&!s.airborne&&!s.connecting);
        boolean recording=s.video!=null&&s.video.recordingRequested();record.setText(recording?"■ Stop rekam":"● Rekam MP4");photo.setEnabled(!s.simulation&&s.connected);record.setEnabled(!s.simulation&&s.connected&&!s.running);
        File dir=s.session==null?SessionStore.latest(this):s.session.directory;int count=dir==null?0:s.session!=null?s.session.photoCount:SessionStore.countPhotos(dir);
        sessionInfo.setText(dir==null?"Belum ada sesi citra Tello":(s.session!=null&&s.session.simulation?"SIMULASI · ":"")+dir.getName()+"\n"+count+" foto · "+(recording?"rekaman masih aktif":"siap diperiksa"));
        export.setEnabled(dir!=null&&!s.running&&!s.airborne&&!recording);
        if(scanInfo!=null){ScanLink sc=s.scan;scanInfo.setText(sc.summary()+"\n"+sc.status);scanConnect.setText(sc.connected()?"Putus laptop":sc.connecting()?"Menyambung…":"Sambungkan laptop");
            scanSend.setText(sc.sending()?"Kirim: ON":"Kirim: OFF");scanSend.setEnabled(sc.connected());scanFinish.setEnabled(sc.connected()&&sc.keyframes>=3&&!s.running);}
        if(share!=null)share.setText(ShareLink.get(this).sharing()?"Siaran: ON":"Bagikan");
        if(phoneInfo!=null){PhoneLink ph=s.phone;phoneInfo.setText(ph.flying()?"Penelepon sedang menerbangkan drone":ph.armed()?"DIIZINKAN · menunggu penelepon lepas landas":ph.status);phoneInfo.setTextColor(ph.flying()||ph.armed()?AMBER:ph.online()?MINT:MUTED);
            phoneConnect.setText(ph.wanted()?"Putus server":"Sambungkan server");phoneConnect.setEnabled(!ph.flying());phoneAllow.setText(ph.armed()?"Cabut izin":"Izinkan");phoneAllow.setEnabled(ph.online());phoneAllow.setAlpha(ph.online()?1:.45f);}
        int signature=s.log.hashCode();if(signature!=renderedLog){renderedLog=signature;StringBuilder lines=new StringBuilder();for(int n=Math.max(0,s.log.size()-10);n<s.log.size();n++)lines.append(s.log.get(n)).append('\n');eventLog.setText(lines.length()==0?"Belum ada peristiwa":lines.toString());}
        resizeVideo();
    }
    private void exportDataset(){if(service==null||!canOpenFiles())return;if(service.running||service.video!=null&&service.video.recordingRequested()){toast("Selesaikan misi dan rekaman sebelum mengekspor.");return;}File file=service.session==null?SessionStore.latest(this):service.session.directory;if(file==null){toast("Belum ada sesi citra.");return;}if(SessionStore.countPhotos(file)<3){toast("Ambil minimal3 foto asli untuk rekonstruksi. Simulator tidak menghasilkan dataset citra.");return;}pendingExport=file;startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip").putExtra(Intent.EXTRA_TITLE,"TelloDataset-"+file.getName()+".zip"),EXPORT);}
    private void exportPlan(){if(service==null||!canOpenFiles())return;pendingPlan=SessionStore.planJson(service.plan,satelliteState).toString().getBytes(StandardCharsets.UTF_8);startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/json").putExtra(Intent.EXTRA_TITLE,"Tello-rencana.json"),EXPORT_PLAN);}
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(result!=RESULT_OK||data==null||data.getData()==null)return;Uri uri=data.getData();
        if(request==IMPORT_MAP){io.execute(()->{try{byte[] bytes=readBounded(getContentResolver().openInputStream(uri),8*1024*1024);MapData parsed=MapData.read(new ByteArrayInputStream(bytes));Files.write(new File(getFilesDir(),"last_map.tmap").toPath(),bytes);main.post(()->showMap(parsed));}catch(Exception error){main.post(()->toast("Impor peta gagal: "+error.getMessage()));}});}
        else if(request==EXPORT&&pendingExport!=null){File folder=pendingExport;pendingExport=null;io.execute(()->{try(OutputStream out=getContentResolver().openOutputStream(uri)){if(out==null)throw new IOException("Tujuan tidak tersedia");SessionStore.exportDirectory(folder,out);main.post(()->toast("Dataset ZIP tersimpan. Pindahkan ke laptop untuk rekonstruksi."));}catch(Exception error){main.post(()->toast("Ekspor gagal: "+error.getMessage()));}});}
        else if(request==EXPORT_PLAN&&pendingPlan!=null){byte[] bytes=pendingPlan;pendingPlan=null;io.execute(()->{try(OutputStream out=getContentResolver().openOutputStream(uri)){if(out==null)throw new IOException("Tujuan tidak tersedia");out.write(bytes);main.post(()->toast("Rencana JSON tersimpan."));}catch(Exception error){main.post(()->toast("Rencana belum tersimpan."));}});}
    }
    private static byte[] readBounded(InputStream input,int max)throws IOException{if(input==null)throw new IOException("Berkas tidak dapat dibuka");try(InputStream in=input;ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1){if(out.size()+n>max)throw new IOException("Berkas terlalu besar");out.write(b,0,n);}return out.toByteArray();}}
    private void restoreMap(){File cached=new File(getFilesDir(),"last_map.tmap");if(!cached.isFile())return;io.execute(()->{try{MapData loaded=MapData.read(new FileInputStream(cached));main.post(()->showMap(loaded));}catch(IOException ignored){}});}
    private void showMap(MapData value){if(isDestroyed())return;map=value;cloud.data(value);mapInfo.setText(value.label+"\n"+value.colors.length+" titik · kamera terdaftar "+value.registered+"/"+value.images+"\nSkala relatif; orientasi dari kamera, bukan arah utara.");}
    private void showWorkflow(){new AlertDialog.Builder(this).setTitle("Android → laptop → peta").setMessage("1. Terbang dan ambil foto objek/lingkungan bertekstur dari beberapa sudut.\n2. Ekspor dataset ZIP dan salin ke laptop.\n3. Jalankan alat reconstruct.ps1 dari paket pendamping.\n4. Buka laporan laptop, lalu salin hasil map.tmap ke HP.\n5. Impor di sini untuk tampilan point cloud3D dan proyeksi2D.\n\nModel awal berskala relatif. Foto tidak harus mengandung GPS; lintasan perintah tidak dipakai sebagai ukuran nyata.").setPositiveButton("Mengerti",null).show();}
    private SatelliteView.Listener satelliteListener(){return new SatelliteView.Listener(){
        @Override public void changed(){updateSatelliteUi();if(satellite!=null)satellite.invalidate();if(flightSatellite!=null)flightSatellite.invalidate();if(fullSatellite!=null)fullSatellite.invalidate();}
        @Override public void home(double lat,double lon){if(!editMap())return;satelliteState.home(lat,lon);satellite.edit(SatelliteView.Edit.PAN);if(fullSatellite!=null)fullSatellite.edit(SatelliteView.Edit.PAN);updateSatelliteUi();if(fullSatellite!=null)fullSatellite.focus();else satellite.focus();toast("H ditandai manual. Atur arah depan drone sebelum mulai.");}
        @Override public void point(double lat,double lon){if(!editMap()||!satelliteState.hasHome)return;try{Mission.Point local=satelliteState.reference().local(lat,lon);double xx=Math.round(local.x*20)/20.0,yy=Math.round(local.y*20)/20.0;
            if(xx < -6||xx > 6||yy < -2||yy > 8)throw new IllegalArgumentException("Titik di luar area lokal Tello: X ±6 m, Y −2 sampai 8 m. Perbesar peta di sekitar H.");
            if(manualPoints.size()>=30)throw new IllegalArgumentException("Maksimal 29 titik setelah H.");Mission.Point point=new Mission.Point(xx,yy);
            if(point.distance(manualPoints.get(manualPoints.size()-1))<.2)throw new IllegalArgumentException("Jarak antar titik minimal 20 cm.");
            ArrayList<Mission.Point> candidate=new ArrayList<>(manualPoints);candidate.add(point);int altitude=new int[]{100,120,150,200}[height.getSelectedItemPosition()],velocity=new int[]{10,20,30,40}[speed.getSelectedItemPosition()];Mission.custom(candidate,altitude,velocity);
            manualPoints.add(point);template.setSelection(2);applyPlan();satellite.edit(SatelliteView.Edit.POINT);updateSatelliteUi();
        }catch(IllegalArgumentException error){toast(error.getMessage());}}
    };}
    private boolean editMap(){if(service!=null&&(service.running||service.airborne||service.busy)){toast("Selesaikan misi atau mendarat sebelum mengubah referensi peta.");return false;}return true;}
    private void layer(boolean satelliteLayer){if(!editMap())return;satelliteState.satellite=satelliteLayer;satelliteState.save();updateSatelliteUi();}
    private void updateSatelliteUi(){
        if(satellite==null||flightSatellite==null||satelliteInfo==null)return;boolean selected=satelliteState.satellite;
        satellite.setVisibility(selected?View.VISIBLE:View.GONE);route.setVisibility(selected?View.GONE:View.VISIBLE);
        flightSatellite.setVisibility(selected&&satelliteState.hasHome?View.VISIBLE:View.GONE);flightRoute.setVisibility(selected&&satelliteState.hasHome?View.GONE:View.VISIBLE);
        satelliteCredits.setVisibility(selected?View.VISIBLE:View.GONE);flightCredits.setVisibility(selected&&satelliteState.hasHome?View.VISIBLE:View.GONE);
        layerSatellite.setTextColor(selected?GREEN:MUTED);layerGrid.setTextColor(selected?MUTED:GREEN);
        String key=String.format(Locale.US,"%.4f,%.4f,%d,%d",satelliteState.centerLat,satelliteState.centerLon,Math.min(19,(int)satelliteState.zoom),imagery.attributionVersion());
        if(!key.equals(creditKey)){creditKey=key;creditCache=imagery.attribution(satelliteState.centerLat,satelliteState.centerLon,Math.min(19,(int)satelliteState.zoom));}
        satelliteCredits.setText(creditCache);flightCredits.setText(creditCache);if(fullSatelliteCredits!=null)fullSatelliteCredits.setText(creditCache);
        satelliteInfo.setText(satelliteState.hasHome?String.format(Locale.US,"H manual: %.6f, %.6f\nDepan +Y: %.0f° dari utara · zoom %.1f%s",satelliteState.homeLat,satelliteState.homeLon,satelliteState.bearing,satelliteState.zoom,satelliteState.hasPhone?String.format(Locale.US,"\nTitik biru = HP, akurasi ±%.0f m; bukan drone",satelliteState.phoneAccuracy):""):String.format(Locale.US,"Pusat: %.6f, %.6f · zoom %.1f\nTentukan H dan arah untuk menampilkan rute.",satelliteState.centerLat,satelliteState.centerLon,satelliteState.zoom));
        homeButton.setText(satellite.edit()==SatelliteView.Edit.HOME?"Ketuk H di peta":"Atur H");pointButton.setText(satellite.edit()==SatelliteView.Edit.POINT?"Ketuk titik di peta":"Tambah titik");bearingButton.setText(String.format(Locale.US,"Arah depan · %.0f° dari utara",satelliteState.bearing));
        if(fullSatellite!=null){fullSatellite.invalidate();fullSatelliteInfo.setText(satelliteInfo.getText());}
    }
    private void fullMap(){
        if(!editMap())return;satelliteState.satellite=true;updateSatelliteUi();Dialog dialog=new Dialog(this);LinearLayout page=column();page.setBackgroundColor(BG);page.setPadding(d(8),d(12),d(8),d(10));
        LinearLayout heading=row();TextView title=text("PETA SATELIT",17,INK,true);heading.addView(title,new LinearLayout.LayoutParams(0,-2,1));heading.addView(button("Tutup",CARD,dialog::dismiss),new LinearLayout.LayoutParams(d(80),d(46)));page.addView(heading);
        fullSatelliteInfo=text("",11,AMBER,false);fullSatelliteInfo.setPadding(d(5),d(8),d(5),d(8));page.addView(fullSatelliteInfo);
        fullSatellite=new SatelliteView(this,satelliteState,imagery,satelliteListener());if(service!=null)fullSatellite.plan(service.plan);SatelliteView view=fullSatellite;
        LinearLayout edits=row();weighted(edits,button("Geser",CARD,()->view.edit(SatelliteView.Edit.PAN)),44);weighted(edits,button("Tandai H",CARD,()->{view.edit(SatelliteView.Edit.HOME);toast("Ketuk lokasi lepas landas H.");}),44);weighted(edits,button("Tambah titik",CARD,()->{if(!satelliteState.hasHome){toast("Tentukan H dahulu.");return;}view.edit(SatelliteView.Edit.POINT);toast("Ketuk titik rute di dekat H.");}),44);weighted(edits,button("Arah",CARD,this::bearing),44);page.addView(edits);
        page.addView(view,new LinearLayout.LayoutParams(-1,0,1));fullSatelliteCredits=text("",9,MUTED,false);fullSatelliteCredits.setPadding(d(4),d(6),d(4),d(6));fullSatelliteCredits.setOnClickListener(v->openImagerySource());page.addView(fullSatelliteCredits);
        LinearLayout zooms=row();weighted(zooms,button("−",CARD,()->view.zoom(-1)),44);weighted(zooms,button("+",CARD,()->view.zoom(1)),44);weighted(zooms,button("Fokus rute",CARD,()->{if(satelliteState.hasHome)view.focus();else toast("Tentukan H dahulu.");}),44);weighted(zooms,button("Coba lagi",CARD,imagery::retry),44);page.addView(zooms);
        LinearLayout find=row();weighted(find,button("Lokasi HP",CARD,this::phoneLocation),44);weighted(find,button("Koordinat",CARD,this::coordinates),44);page.addView(find);
        dialog.setContentView(page);dialog.setOnDismissListener(dismissed->{fullSatellite=null;fullSatelliteInfo=null;fullSatelliteCredits=null;satelliteState.save();satellite.invalidate();flightSatellite.invalidate();updateSatelliteUi();});dialog.show();if(dialog.getWindow()!=null){dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);dialog.getWindow().setLayout(-1,(int)(getResources().getDisplayMetrics().heightPixels*.94f));}updateSatelliteUi();
    }
    private void coordinates(){if(!editMap())return;EditText input=new EditText(this);input.setSingleLine();input.setText(String.format(Locale.US,"%.6f, %.6f",satelliteState.centerLat,satelliteState.centerLon));input.setHint("-6.175400, 106.827200");input.setTextSize(16);input.setPadding(d(18),d(12),d(18),d(12));
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Pusat peta · lintang, bujur").setMessage("Masukkan koordinat, bukan alamat. Contoh: -6.175400, 106.827200. Setelah itu tandai H di peta.").setView(input).setNegativeButton("Kembali",null).setPositiveButton("Tampilkan",null).create();
        dialog.setOnShowListener(v->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view->{try{String[] p=input.getText().toString().trim().split("[,;\\s]+");if(p.length!=2)throw new IllegalArgumentException();double lat=Double.parseDouble(p[0]),lon=Double.parseDouble(p[1]);if(!GeoReference.valid(lat,lon))throw new IllegalArgumentException();satelliteState.centerLat=lat;satelliteState.centerLon=lon;satelliteState.zoom=19;satelliteState.satellite=true;satelliteState.save();satellite.invalidate();flightSatellite.invalidate();updateSatelliteUi();dialog.dismiss();}catch(IllegalArgumentException bad){input.setError("Gunakan lintang dan bujur yang valid dengan titik desimal.");}}));dialog.show();
    }
    private void bearing(){if(!editMap())return;EditText input=new EditText(this);input.setSingleLine();input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER|android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);input.setText(String.format(Locale.US,"%.0f",satelliteState.bearing));input.setPadding(d(18),d(10),d(18),d(10));
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("Arah depan drone di H").setMessage("0° = utara, 90° = timur, 180° = selatan, 270° = barat. Arahkan hidung drone sesuai angka ini. Tello tidak mengukur arah geografis ini otomatis.").setView(input).setNegativeButton("Kembali",null).setPositiveButton("Terapkan arah",null).create();
        dialog.setOnShowListener(v->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view->{try{double value=Double.parseDouble(input.getText().toString().trim().replace(',','.'));if(!Double.isFinite(value)||value<0||value>=360)throw new IllegalArgumentException();satelliteState.bearing=value;satelliteState.save();satellite.invalidate();flightSatellite.invalidate();updateSatelliteUi();dialog.dismiss();}catch(IllegalArgumentException bad){input.setError("Masukkan 0 sampai kurang dari 360 derajat.");}}));dialog.show();
    }
    private boolean acceptablePhoneLocation(Location value){if(value==null||!value.hasAccuracy()||!GeoReference.valid(value.getLatitude(),value.getLongitude())||!Float.isFinite(value.getAccuracy())||value.getAccuracy()>5000)return false;long age=SystemClock.elapsedRealtime()-value.getElapsedRealtimeNanos()/1_000_000;return age>=0&&age<=120000;}
    @android.annotation.SuppressLint("MissingPermission") private void phoneLocation(){
        if(!editMap())return;boolean fine=checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED,coarse=checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED;
        if(!fine&&!coarse){requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,android.Manifest.permission.ACCESS_COARSE_LOCATION},19);return;}stopLocation();Location best=null;
        for(String provider:new String[]{LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER})try{if(provider.equals(LocationManager.GPS_PROVIDER)&&!fine)continue;Location cached=locations.getLastKnownLocation(provider);if(acceptablePhoneLocation(cached)&&(best==null||cached.getAccuracy()<best.getAccuracy()))best=cached;}catch(RuntimeException ignored){}
        if(best!=null){usePhoneLocation(best);return;}
        locationListener=new LocationListener(){@Override public void onLocationChanged(Location value){if(acceptablePhoneLocation(value))usePhoneLocation(value);}@Override public void onProviderEnabled(String provider){}@Override public void onProviderDisabled(String provider){}@Override public void onStatusChanged(String provider,int status,Bundle extra){}};
        boolean started=false;for(String provider:new String[]{LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER})try{if(provider.equals(LocationManager.GPS_PROVIDER)&&!fine)continue;if(locations.isProviderEnabled(provider)){locations.requestLocationUpdates(provider,1000,0,locationListener,Looper.getMainLooper());started=true;}}catch(RuntimeException ignored){}
        if(started){toast("Mencari lokasi HP… H tetap perlu ditandai manual.");main.postDelayed(locationTimeout,15000);}else{stopLocation();toast("Aktifkan lokasi HP atau masukkan koordinat peta secara manual.");}
    }
    private void usePhoneLocation(Location value){stopLocation();if(!resumed||!editMap())return;satelliteState.phoneLat=value.getLatitude();satelliteState.phoneLon=value.getLongitude();satelliteState.phoneAccuracy=value.getAccuracy();satelliteState.hasPhone=true;satelliteState.centerLat=value.getLatitude();satelliteState.centerLon=value.getLongitude();satelliteState.zoom=value.getAccuracy()>100?16:20;satelliteState.satellite=true;satelliteState.save();satellite.invalidate();flightSatellite.invalidate();updateSatelliteUi();toast(String.format(Locale.US,"Pusat peta mengikuti HP (±%.0f m). Tandai H pada lokasi drone.",value.getAccuracy()));}
    private void stopLocation(){main.removeCallbacks(locationTimeout);if(locationListener!=null&&locations!=null)try{locations.removeUpdates(locationListener);}catch(RuntimeException ignored){}locationListener=null;}
    private void openImagerySource(){if(canOpenFiles())startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://www.arcgis.com/home/item.html?id=10df2279f9684e4a9f6a7f08febac2a9")));}
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants){super.onRequestPermissionsResult(request,permissions,grants);if(request==19){if(checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED||checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED)phoneLocation();else toast("Tanpa izin lokasi, peta tetap bisa digeser atau memakai koordinat manual.");}}
    private void toast(String text){Toast.makeText(this,text,Toast.LENGTH_LONG).show();}
    private void leave(){if(service!=null&&(service.running||service.airborne||service.busy)){toast("Gunakan Land dan tunggu drone mendarat sebelum kembali.");return;}if(service!=null)service.disconnect();finish();}
    @Override public void onBackPressed(){leave();}
}
