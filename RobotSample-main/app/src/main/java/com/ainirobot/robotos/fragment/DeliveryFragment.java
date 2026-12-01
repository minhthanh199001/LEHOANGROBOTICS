package com.ainirobot.robotos.fragment;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.drawable.ColorDrawable;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.os.RemoteException;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import android.view.LayoutInflater;
import android.view.ViewGroup;
import androidx.fragment.app.Fragment;

import com.ainirobot.coreservice.client.Definition;
import com.ainirobot.coreservice.client.RobotApi;
import com.ainirobot.coreservice.client.StatusListener;
import com.ainirobot.coreservice.client.actionbean.Pose;
import com.ainirobot.coreservice.client.listener.ActionListener;
import com.ainirobot.coreservice.client.listener.CommandListener;
import com.ainirobot.coreservice.client.robotsetting.RobotSettingApi;
import com.ainirobot.robotos.MainActivity;
import com.ainirobot.robotos.R;
import com.ainirobot.robotos.bridge.RobotBridgeManager;
import com.ainirobot.robotos.bridge.RobotBridgeServer;
import com.ainirobot.robotos.bridge.RobotMapManager;
import com.ainirobot.robotos.bridge.RobotPosePersistenceManager;
import com.ainirobot.robotos.bridge.TTSPlayer;
import com.ainirobot.robotos.maputils.GlobalData;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public class DeliveryFragment extends Fragment {

    private static final String TAG = "DeliveryFragment";

    // 3 Tray Slots (Tầng 1, Tầng 2, Tầng 3)
    public static class TraySlot {
        public int number;
        public String destination = "";
        public String targetMap = "";
        public String targetFloorLabel = "";

        public TraySlot(int number) {
            this.number = number;
        }

        public boolean hasDestination() {
            return !TextUtils.isEmpty(destination);
        }
    }

    private final TraySlot[] mTraySlots = new TraySlot[] {
            new TraySlot(1),
            new TraySlot(2),
            new TraySlot(3)
    };

    private int mActiveTray = 1; // 1, 2, or 3
    private String mCurrentMap = "";
    private boolean mHasUserSelectedFloorTab = false;
    private final List<String> mStationsList = new ArrayList<>();

    // Listener for map changes triggered by Desktop PC
    private final RobotMapManager.OnMapPlacesChangedListener mMapPlacesListener = new RobotMapManager.OnMapPlacesChangedListener() {
        @Override
        public void onPlacesChanged(final String mapName) {
            if (getActivity() != null) {
                getActivity().runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        Log.i(TAG, "Map places changed (" + mapName + "), reloading stations in DeliveryFragment...");
                        if (!TextUtils.isEmpty(mapName)) {
                            mCurrentMap = mapName;
                            if (!mHasUserSelectedFloorTab || TextUtils.isEmpty(mSelectedFloorMap)) {
                                mSelectedFloorMap = mapName;
                                mSelectedFloorLabel = "";
                            }
                            if (GlobalData.getInstance() != null) {
                                GlobalData.getInstance().setCurrentMapName(mapName);
                            }
                        }
                        refreshFloorTabsUi();
                        loadStationsFromMap();
                    }
                });
            }
        }
    };

    private BroadcastReceiver mBatteryReceiver;

    // 1. Delivery Screen Views
    private View mPanelDeliveryConfig;
    private TextView mBtnMenuDots;
    private TextView mBtnLocationFloor;
    private TextView mTvLocalizationStatus;
    private View mBtnChargeDock;
    private TextView mBtnLanguage;
    private TextView mBtnDishCollection;
    private TextView mTvBadgeTray1;
    private TextView mTvBadgeTray2;
    private TextView mTvBadgeTray3;
    private TextView mTvHeaderDestinations;

    // 8. Language Selection Screen Views
    private LinearLayout mPanelLanguageSelect;
    private TextView mBtnLangBack;
    private TextView mTvLangTitle;
    private TextView mTvLangClock;
    private TextView mTvLangBattery;
    private RelativeLayout mLangItemVi;
    private RelativeLayout mLangItemEn;
    private RelativeLayout mLangItemZh;
    private RelativeLayout mLangItemZht;
    private RelativeLayout mLangItemJa;
    private RelativeLayout mLangItemKo;
    private RelativeLayout mLangItemTh;
    private RelativeLayout mLangItemId;
    private RelativeLayout mLangItemDe;
    private TextView mIcCheckVi;
    private TextView mIcCheckEn;
    private TextView mIcCheckZh;

    // 9. Table Clearing / Busboy Mode Views
    private RelativeLayout mPanelCollectionMode;
    private TextView mBtnCollectionMenuDots;
    private TextView mTvCollectionClock;
    private TextView mTvCollectionBattery;
    private Button mBtnCollectionLocal;
    private Button mBtnCollectionWashroom;

    private static final String PREF_KEY_LANGUAGE_IS_EN = "pref_key_language_is_en";
    private boolean mIsEnglish = false;
    private TextView mBtnModeTray;
    private TextView mTvClockTime;
    private TextView mTvBatteryPill;
    private LinearLayout mContainerFloorTabs;
    private HorizontalScrollView mScrollFloorTabs;
    private String mSelectedFloorMap = "";
    private String mSelectedFloorLabel = "";

    private RelativeLayout mShelfTray1;
    private TextView mTvTray1Status;
    private TextView mBtnClearTray1;

    private RelativeLayout mShelfTray2;
    private TextView mTvTray2Status;
    private TextView mBtnClearTray2;

    private RelativeLayout mShelfTray3;
    private TextView mTvTray3Status;
    private TextView mBtnClearTray3;

    private TextView mBtnTrayFloatingBell;
    private LinearLayout mContainerStationButtons;
    private Button mBtnSlowDelivery;
    private Button mBtnFastDelivery;

    // 2. Left Slide-In Drawer Views
    private RelativeLayout mPanelLeftDrawer;
    private View mViewDrawerScrim;
    private TextView mBtnDrawerPower;
    private TextView mBtnDrawerClose;
    private RelativeLayout mBtnMenuReturnHome;
    private RelativeLayout mBtnMenuElevatorConfig;
    private RelativeLayout mBtnMenuRelocalize;
    private RelativeLayout mBtnMenuSwitchMode;
    private RelativeLayout mBtnMenuSettings;
    private RelativeLayout mBtnMenuMusic;
    private RelativeLayout mBtnMenuHistory;
    private TextView mTvMusicTitle;
    private TextView mBtnMusicSwitch;
    private CountDownTimer mDrawerTimer;

    // 3. Mode Switch Screen Views
    private LinearLayout mPanelModeSwitch;
    private TextView mBtnModeBack;
    private LinearLayout mModeBtnTransport;
    private LinearLayout mModeBtnPromo;
    private LinearLayout mModeBtnCruise;
    private LinearLayout mModeBtnCollection;

    // 4. Settings Screen Views
    private LinearLayout mPanelSettings;
    private TextView mBtnSettingsBack;
    private RelativeLayout mRowElevatorConfig;
    private TextView mTvValElevatorConfig;
    private RelativeLayout mRowSpeedFast;
    private TextView mTvValSpeedFast;
    private RelativeLayout mRowSpeedWater;
    private TextView mTvValSpeedWater;
    private RelativeLayout mRowSpeedReturn;
    private TextView mTvValSpeedReturn;
    private RelativeLayout mRowDestCategories;
    private RelativeLayout mRowStartPoint;
    private RelativeLayout mRowStopScreenTime;
    private TextView mTvValStopConfirm;
    private RelativeLayout mRowTableWaitTime;
    private TextView mTvValTableWaitTime;
    private RelativeLayout mRowBroadcastInterval;
    private TextView mTvValBroadcastInterval;
    private Button mBtnOpenDevTools;

    // 7. LeHoang Cloud Server Views & Status
    private TextView mTvCloudConnectionBadge;
    private TextView mTvCloudSiteInfo;
    private TextView mTvCloudRobotId;
    private TextView mTvCloudServerUrl;
    private Button mBtnCloudPair;
    private Button mBtnCloudUnpair;
    private View mBtnTopBarCloud;
    private TextView mTvTopBarCloudIcon;
    private TextView mTvTopBarCloudStatus;
    private View mBtnMenuCloud;
    private TextView mTvMenuCloudStatus;
    private com.ainirobot.robotos.cloud.CloudRobotManager.CloudStatusListener mCloudStatusListener;

    // 6. Minimalist Cruise (Tuần Tra) Mode Views & State
    private TextView mTagUsingTransport;
    private TextView mTagUsingCruise;
    private LinearLayout mPanelCruiseConfig;
    private TextView mBtnCruiseBack;
    private TextView mTvCruiseHeaderTitle;
    private TextView mTvCruiseModeBadge;
    private TextView mBtnCruiseSelectAll;
    private TextView mBtnCruiseClearAll;
    private LinearLayout mContainerCruiseStations;
    private TextView mTvCruiseRouteSummary;
    private TextView mBtnCruiseDwell10s;
    private TextView mBtnCruiseDwell20s;
    private TextView mBtnCruiseDwell30s;
    private TextView mBtnCruiseLoop1;
    private TextView mBtnCruiseLoop2;
    private TextView mBtnCruiseLoopInfinite;
    private Button mBtnStartCruise;

    // 7. Active Cruising Overlay Views
    private LinearLayout mOverlayCruising;
    private TextView mTvCruiseActiveTitle;
    private TextView mTvCruiseActiveLoopInfo;
    private TextView mTvCruiseActiveCurrentDest;
    private LinearLayout mPanelCruiseArrival;
    private TextView mTvCruiseArrivalStation;
    private TextView mTvCruiseCountdown;
    private Button mBtnCruiseNext;
    private Button mBtnCruisePauseResume;
    private Button mBtnCruiseFinish;

    // Cruise Engine State
    private static final int MODE_DELIVERY = 1;
    private static final int MODE_CRUISE = 2;
    private static final int MODE_PROMO = 3;
    private static final int MODE_COLLECTION = 4;
    private int mCurrentActiveMode = MODE_DELIVERY;

    private final List<String> mCruiseSelectedStations = new ArrayList<>();
    private int mCruiseDwellTimeSec = 20;
    private int mCruiseTotalLoops = 1; // -1 for infinite
    private int mCruiseCurrentLoop = 1;
    private int mCruiseCurrentIndex = 0;
    private float mCruiseSpeed = 0.6f;
    private String mCruiseGreetingSpeech = "Đã đến điểm dừng";
    private boolean mIsCruising = false;
    private boolean mIsCruisePaused = false;
    private CountDownTimer mCruiseArrivalTimer;
    private long mCruiseRemainingMillis = 0;
    private boolean mIsArrivedAtCruisePoint = false;
    private boolean mIsEmergencyStopped = false;
    private StatusListener mEmergencyListener;

    // 5. Delivering In-Progress Overlay Views
    private LinearLayout mOverlayDelivering;
    private ImageView mIvDeliveryAdBanner;
    private ImageView mIvCruisingAdBanner;
    private ImageView mActiveAdBanner;
    private int mAdSlideIndex = 0;
    private boolean mIsAdPlaying = false;
    private final Runnable mAdSlideshowRunnable = new Runnable() {
        @Override
        public void run() {
            if (!mIsAdPlaying || mActiveAdBanner == null)
                return;
            java.util.List<java.io.File> files = com.ainirobot.robotos.cloud.AdMediaManager.getInstance()
                    .getCachedAdFiles();
            if (files.isEmpty()) {
                stopDeliveryAdSlideshow();
                return;
            }
            if (mAdSlideIndex >= files.size())
                mAdSlideIndex = 0;
            try {
                android.graphics.Bitmap bmp = android.graphics.BitmapFactory
                        .decodeFile(files.get(mAdSlideIndex).getAbsolutePath());
                if (bmp != null) {
                    mActiveAdBanner.setImageBitmap(bmp);
                }
            } catch (Throwable ignored) {
            }
            mAdSlideIndex = (mAdSlideIndex + 1) % files.size();
            long delayMs = com.ainirobot.robotos.cloud.AdMediaManager.getInstance().getIntervalSec() * 1000L;
            mHandler.postDelayed(this, delayMs);
        }
    };

    private void startDeliveryAdSlideshow(ImageView target) {
        if (target == null)
            return;
        com.ainirobot.robotos.cloud.AdMediaManager ads = com.ainirobot.robotos.cloud.AdMediaManager.getInstance();
        if (!ads.isAdsEnabled() || ads.getCachedAdFiles().isEmpty()) {
            stopDeliveryAdSlideshow();
            return;
        }
        mActiveAdBanner = target;
        target.setVisibility(View.VISIBLE);
        mIsAdPlaying = true;
        mAdSlideIndex = 0;
        mHandler.removeCallbacks(mAdSlideshowRunnable);
        mHandler.post(mAdSlideshowRunnable);
    }

    private void stopDeliveryAdSlideshow() {
        mIsAdPlaying = false;
        mHandler.removeCallbacks(mAdSlideshowRunnable);
        if (mIvDeliveryAdBanner != null)
            mIvDeliveryAdBanner.setVisibility(View.GONE);
        if (mIvCruisingAdBanner != null)
            mIvCruisingAdBanner.setVisibility(View.GONE);
        mActiveAdBanner = null;
    }

    private TextView mTvRobotEyeLeft;
    private TextView mTvRobotEyeRight;
    private TextView mTvDeliveryTitle;
    private TextView mTvDeliveryCurrentTarget;
    private TextView mTvDeliveryTrayInfo;
    private TextView mTvDeliveryArrivalPrompt;
    private Button mBtnConfirmTaken;
    private Button mBtnAbortDelivery;

    // Delivery Process State
    private boolean mIsDelivering = false;
    private boolean mIsReturningHome = false;
    private final List<TraySlot> mActiveDeliveryQueue = new ArrayList<>();
    private int mCurrentQueueIndex = 0;
    private CountDownTimer mArrivalTimer;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private float mCurrentSpeed = 0.5f;

    // Configurable Settings Values
    private float mSpeedFast = 0.7f;
    private float mSpeedWater = 0.5f;
    private float mSpeedReturn = 0.6f;
    private int mTableWaitTimeSec = 30;

    // Localization State & Monitor
    private boolean mIsEstimateValid = false;
    private Runnable mLocalizationCheckerRunnable;

    // Multi-Floor Elevator Mission Runner (Nhiệm vụ Thang Máy Liên Tầng)
    private RelativeLayout mBtnMenuElevatorTest;

    private enum ElevatorMissionStep {
        IDLE,
        STEP_1_GOING_TO_HALL,
        STEP_1_ARRIVED_HALL,
        STEP_2_ENTERING_CABIN,
        STEP_2_IN_CABIN,
        STEP_3_SWITCHING_MAP_AND_RELOCALIZING,
        STEP_4_EXITING_AND_GOING_TO_TABLE,
        STEP_4_DELIVERING_AT_TABLE,

        STEP_RETURN_GOING_TO_HALL,
        STEP_RETURN_ARRIVED_HALL,
        STEP_RETURN_ENTERING_CABIN,
        STEP_RETURN_IN_CABIN,
        STEP_RETURN_SWITCHING_MAP_AND_RELOCALIZING,
        STEP_RETURN_EXITING_AND_GOING_HOME,
        STEP_RETURN_COMPLETED
    }

    private ElevatorMissionStep mElevatorMissionStep = ElevatorMissionStep.IDLE;
    private Dialog mElevatorMissionDialog = null;
    private String mMissionSourceMap = "";
    private String mMissionTargetMap = "";
    private String mMissionTargetStation = "";
    private String mMissionSourceHallStation = "ChoThangMay";
    private String mMissionCabinStation = "TrongThangMay";
    private String mMissionTargetHallStation = "ChoThangMay";

    // Elevator Mission Dialog View References
    private TextView mMissionTvRoute;
    private TextView mMissionTvStepBadge;
    private TextView mMissionTvStatusTitle;
    private TextView mMissionTvStatusDetail;
    private TextView mMissionTvStep1;
    private TextView mMissionTvStep2;
    private TextView mMissionTvStep3;
    private TextView mMissionTvStep4;
    private TextView mMissionTvStep5;
    private Button mMissionBtnAction;
    private Button mMissionBtnSkip;
    private Button mMissionBtnAbort;

    public static DeliveryFragment newInstance() {
        return new DeliveryFragment();
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        View root = inflater.inflate(R.layout.fragment_delivery, container, false);
        bindViews(root);
        updateClock();
        updateBatteryStatus();
        refreshFloorTabsUi();
        updateElevatorConfigStatusUi();
        loadStationsFromMap();
        refreshTrayShelvesUi();
        initEmergencyListener();

        // Đăng ký lắng nghe thay đổi điểm bản đồ từ Desktop PC
        RobotMapManager.addOnMapPlacesChangedListener(mMapPlacesListener);

        // Đăng ký BroadcastReceiver theo dõi dung lượng pin thực tế
        mBatteryReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                updateBatteryStatus();
            }
        };
        try {
            if (getContext() != null) {
                IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
                getContext().registerReceiver(mBatteryReceiver, filter);
            }
        } catch (Throwable ignored) {
        }

        // Khởi tạo Pose Persistence Manager & Bắt đầu tự động theo dõi vị trí
        if (getContext() != null) {
            RobotPosePersistenceManager.init(getContext());
            RobotPosePersistenceManager.getInstance().startPeriodicTracking();
        }

        // Delay 1.5s để CoreService ổn định, sau đó tự động khôi phục vị trí (Cách 1)
        // và bật giám sát định vị
        mHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                performAutoPoseRestore();
                startLocalizationMonitor();
            }
        }, 1500);

        return root;
    }

    public void switchFragment(Fragment fragment) {
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).switchFragment(fragment);
        }
    }

    private void bindViews(View root) {
        // Main Screen
        mPanelDeliveryConfig = root.findViewById(R.id.panel_delivery_config);
        mBtnMenuDots = root.findViewById(R.id.btn_menu_dots);
        mBtnLocationFloor = root.findViewById(R.id.btn_location_floor);
        mTvLocalizationStatus = root.findViewById(R.id.tv_localization_status);
        mBtnChargeDock = root.findViewById(R.id.btn_charge_dock);
        mBtnLanguage = root.findViewById(R.id.btn_language);
        mBtnDishCollection = root.findViewById(R.id.btn_dish_collection);
        mBtnModeTray = root.findViewById(R.id.btn_mode_tray);
        mTvBadgeTray1 = root.findViewById(R.id.tv_badge_tray_1);
        mTvBadgeTray2 = root.findViewById(R.id.tv_badge_tray_2);
        mTvBadgeTray3 = root.findViewById(R.id.tv_badge_tray_3);
        mTvHeaderDestinations = root.findViewById(R.id.tv_header_destinations);

        // Language Select Overlay Views
        mPanelLanguageSelect = root.findViewById(R.id.panel_language_select);
        mBtnLangBack = root.findViewById(R.id.btn_lang_back);
        mTvLangTitle = root.findViewById(R.id.tv_lang_title);
        mTvLangClock = root.findViewById(R.id.tv_lang_clock);
        mTvLangBattery = root.findViewById(R.id.tv_lang_battery);
        mLangItemVi = root.findViewById(R.id.lang_item_vi);
        mLangItemEn = root.findViewById(R.id.lang_item_en);
        mLangItemZh = root.findViewById(R.id.lang_item_zh);
        mLangItemZht = root.findViewById(R.id.lang_item_zht);
        mLangItemJa = root.findViewById(R.id.lang_item_ja);
        mLangItemKo = root.findViewById(R.id.lang_item_ko);
        mLangItemTh = root.findViewById(R.id.lang_item_th);
        mLangItemId = root.findViewById(R.id.lang_item_id);
        mLangItemDe = root.findViewById(R.id.lang_item_de);
        mIcCheckVi = root.findViewById(R.id.ic_check_vi);
        mIcCheckEn = root.findViewById(R.id.ic_check_en);
        mIcCheckZh = root.findViewById(R.id.ic_check_zh);

        // Collection Mode Views
        mPanelCollectionMode = root.findViewById(R.id.panel_collection_mode);
        mBtnCollectionMenuDots = root.findViewById(R.id.btn_collection_menu_dots);
        mTvCollectionClock = root.findViewById(R.id.tv_collection_clock);
        mTvCollectionBattery = root.findViewById(R.id.tv_collection_battery);
        mBtnCollectionLocal = root.findViewById(R.id.btn_collection_local);
        mBtnCollectionWashroom = root.findViewById(R.id.btn_collection_washroom);

        try {
            if (getContext() != null) {
                SharedPreferences sp = getContext().getSharedPreferences("lehoang_prefs", Context.MODE_PRIVATE);
                mIsEnglish = sp.getBoolean(PREF_KEY_LANGUAGE_IS_EN, false);
            }
        } catch (Throwable ignored) {
        }
        mTvClockTime = root.findViewById(R.id.tv_clock_time);
        mTvBatteryPill = root.findViewById(R.id.tv_battery_pill);
        mContainerFloorTabs = root.findViewById(R.id.container_floor_tabs);
        mScrollFloorTabs = root.findViewById(R.id.scroll_floor_tabs);

        mShelfTray1 = root.findViewById(R.id.shelf_tray_1);
        mTvTray1Status = root.findViewById(R.id.tv_tray_1_status);
        mBtnClearTray1 = root.findViewById(R.id.btn_clear_tray_1);

        mShelfTray2 = root.findViewById(R.id.shelf_tray_2);
        mTvTray2Status = root.findViewById(R.id.tv_tray_2_status);
        mBtnClearTray2 = root.findViewById(R.id.btn_clear_tray_2);

        mShelfTray3 = root.findViewById(R.id.shelf_tray_3);
        mTvTray3Status = root.findViewById(R.id.tv_tray_3_status);
        mBtnClearTray3 = root.findViewById(R.id.btn_clear_tray_3);

        mBtnTrayFloatingBell = root.findViewById(R.id.btn_tray_floating_bell);
        mContainerStationButtons = root.findViewById(R.id.container_station_buttons);
        mBtnSlowDelivery = root.findViewById(R.id.btn_slow_delivery);
        mBtnFastDelivery = root.findViewById(R.id.btn_fast_delivery);

        // Drawer
        mPanelLeftDrawer = root.findViewById(R.id.panel_left_drawer);
        mViewDrawerScrim = root.findViewById(R.id.view_drawer_scrim);
        mBtnDrawerPower = root.findViewById(R.id.btn_drawer_power);
        mBtnDrawerClose = root.findViewById(R.id.btn_drawer_close);
        mBtnMenuReturnHome = root.findViewById(R.id.btn_menu_return_home);
        mBtnMenuElevatorTest = root.findViewById(R.id.btn_menu_elevator_test);
        mBtnMenuElevatorConfig = root.findViewById(R.id.btn_menu_elevator_config);
        mBtnMenuRelocalize = root.findViewById(R.id.btn_menu_relocalize);
        mBtnMenuSwitchMode = root.findViewById(R.id.btn_menu_switch_mode);
        mBtnMenuSettings = root.findViewById(R.id.btn_menu_settings);
        mBtnMenuMusic = root.findViewById(R.id.btn_menu_music);
        mBtnMenuHistory = root.findViewById(R.id.btn_menu_history);
        mTvMusicTitle = root.findViewById(R.id.tv_music_title);
        mBtnMusicSwitch = root.findViewById(R.id.btn_music_switch);

        // Mode Switch
        mPanelModeSwitch = root.findViewById(R.id.panel_mode_switch);
        mBtnModeBack = root.findViewById(R.id.btn_mode_back);
        mModeBtnTransport = root.findViewById(R.id.mode_btn_transport);
        mModeBtnPromo = root.findViewById(R.id.mode_btn_promo);
        mModeBtnCruise = root.findViewById(R.id.mode_btn_cruise);
        mModeBtnCollection = root.findViewById(R.id.mode_btn_collection);

        // Settings
        mPanelSettings = root.findViewById(R.id.panel_settings);
        mBtnSettingsBack = root.findViewById(R.id.btn_settings_back);
        mRowElevatorConfig = root.findViewById(R.id.row_elevator_config);
        mTvValElevatorConfig = root.findViewById(R.id.tv_val_elevator_config);
        mRowSpeedFast = root.findViewById(R.id.row_speed_fast);
        mTvValSpeedFast = root.findViewById(R.id.tv_val_speed_fast);
        mRowSpeedWater = root.findViewById(R.id.row_speed_water);
        mTvValSpeedWater = root.findViewById(R.id.tv_val_speed_water);
        mRowSpeedReturn = root.findViewById(R.id.row_speed_return);
        mTvValSpeedReturn = root.findViewById(R.id.tv_val_speed_return);
        mRowDestCategories = root.findViewById(R.id.row_dest_categories);
        mRowStartPoint = root.findViewById(R.id.row_start_point);
        mRowStopScreenTime = root.findViewById(R.id.row_stop_screen_time);
        mTvValStopConfirm = root.findViewById(R.id.tv_val_stop_confirm);
        mRowTableWaitTime = root.findViewById(R.id.row_table_wait_time);
        mTvValTableWaitTime = root.findViewById(R.id.tv_val_table_wait_time);
        mRowBroadcastInterval = root.findViewById(R.id.row_broadcast_interval);
        mTvValBroadcastInterval = root.findViewById(R.id.tv_val_broadcast_interval);
        mBtnOpenDevTools = root.findViewById(R.id.btn_open_dev_tools);

        // Bind LeHoang Cloud Server Views
        mTvCloudConnectionBadge = root.findViewById(R.id.tv_cloud_connection_badge);
        mTvCloudSiteInfo = root.findViewById(R.id.tv_cloud_site_info);
        mTvCloudRobotId = root.findViewById(R.id.tv_cloud_robot_id);
        mTvCloudServerUrl = root.findViewById(R.id.tv_cloud_server_url);
        mBtnCloudPair = root.findViewById(R.id.btn_cloud_pair);
        mBtnCloudUnpair = root.findViewById(R.id.btn_cloud_unpair);
        mBtnTopBarCloud = root.findViewById(R.id.btn_top_bar_cloud);
        mTvTopBarCloudIcon = root.findViewById(R.id.tv_top_bar_cloud_icon);
        mTvTopBarCloudStatus = root.findViewById(R.id.tv_top_bar_cloud_status);
        mBtnMenuCloud = root.findViewById(R.id.btn_menu_cloud_connect);
        mTvMenuCloudStatus = root.findViewById(R.id.tv_menu_cloud_status);

        // Delivering Overlay
        mOverlayDelivering = root.findViewById(R.id.overlay_delivering);
        mIvDeliveryAdBanner = root.findViewById(R.id.iv_delivery_ad_banner);
        mTvRobotEyeLeft = root.findViewById(R.id.tv_robot_eye_left);
        mTvRobotEyeRight = root.findViewById(R.id.tv_robot_eye_right);
        mTvDeliveryTitle = root.findViewById(R.id.tv_delivery_title);
        mTvDeliveryCurrentTarget = root.findViewById(R.id.tv_delivery_current_target);
        mTvDeliveryTrayInfo = root.findViewById(R.id.tv_delivery_tray_info);
        mTvDeliveryArrivalPrompt = root.findViewById(R.id.tv_delivery_arrival_prompt);
        mBtnConfirmTaken = root.findViewById(R.id.btn_confirm_taken);

        // Bind Minimalist Cruise & Mode Switch views
        mTagUsingTransport = root.findViewById(R.id.tag_using_transport);
        mTagUsingCruise = root.findViewById(R.id.tag_using_cruise);
        mPanelCruiseConfig = root.findViewById(R.id.panel_cruise_config);
        mBtnCruiseBack = root.findViewById(R.id.btn_cruise_back);
        mTvCruiseHeaderTitle = root.findViewById(R.id.tv_cruise_header_title);
        mTvCruiseModeBadge = root.findViewById(R.id.tv_cruise_mode_badge);
        mBtnCruiseSelectAll = root.findViewById(R.id.btn_cruise_select_all);
        mBtnCruiseClearAll = root.findViewById(R.id.btn_cruise_clear_all);
        mContainerCruiseStations = root.findViewById(R.id.container_cruise_station_buttons);
        mTvCruiseRouteSummary = root.findViewById(R.id.tv_cruise_route_summary);
        mBtnCruiseDwell10s = root.findViewById(R.id.btn_cruise_dwell_10s);
        mBtnCruiseDwell20s = root.findViewById(R.id.btn_cruise_dwell_20s);
        mBtnCruiseDwell30s = root.findViewById(R.id.btn_cruise_dwell_30s);
        mBtnCruiseLoop1 = root.findViewById(R.id.btn_cruise_loop_1);
        mBtnCruiseLoop2 = root.findViewById(R.id.btn_cruise_loop_2);
        mBtnCruiseLoopInfinite = root.findViewById(R.id.btn_cruise_loop_infinite);
        mBtnStartCruise = root.findViewById(R.id.btn_start_cruise);

        mOverlayCruising = root.findViewById(R.id.overlay_cruising);
        mIvCruisingAdBanner = root.findViewById(R.id.iv_cruising_ad_banner);
        mTvCruiseActiveTitle = root.findViewById(R.id.tv_cruise_active_title);
        mTvCruiseActiveLoopInfo = root.findViewById(R.id.tv_cruise_active_loop_info);
        mTvCruiseActiveCurrentDest = root.findViewById(R.id.tv_cruise_active_current_dest);
        mPanelCruiseArrival = root.findViewById(R.id.panel_cruise_arrival);
        mTvCruiseArrivalStation = root.findViewById(R.id.tv_cruise_arrival_station);
        mTvCruiseCountdown = root.findViewById(R.id.tv_cruise_countdown);
        mBtnCruiseNext = root.findViewById(R.id.btn_cruise_next);
        mBtnCruisePauseResume = root.findViewById(R.id.btn_cruise_pause_resume);
        mBtnCruiseFinish = root.findViewById(R.id.btn_cruise_finish);

        setupCruiseControls();
        mBtnAbortDelivery = root.findViewById(R.id.btn_abort_delivery);

        setupClickListeners();
        applyLanguage(mIsEnglish, false);
    }

    private void setupClickListeners() {
        // Shelf Tray Clicks
        mShelfTray1.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mActiveTray = 1;
                refreshTrayShelvesUi();
            }
        });

        mShelfTray2.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mActiveTray = 2;
                refreshTrayShelvesUi();
            }
        });

        mShelfTray3.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mActiveTray = 3;
                refreshTrayShelvesUi();
            }
        });

        // Clear buttons on shelves
        mBtnClearTray1.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mTraySlots[0].destination = "";
                mTraySlots[0].targetMap = "";
                mTraySlots[0].targetFloorLabel = "";
                mActiveTray = 1;
                refreshTrayShelvesUi();
            }
        });

        mBtnClearTray2.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mTraySlots[1].destination = "";
                mTraySlots[1].targetMap = "";
                mTraySlots[1].targetFloorLabel = "";
                mActiveTray = 2;
                refreshTrayShelvesUi();
            }
        });

        mBtnClearTray3.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                mTraySlots[2].destination = "";
                mTraySlots[2].targetMap = "";
                mTraySlots[2].targetFloorLabel = "";
                mActiveTray = 3;
                refreshTrayShelvesUi();
            }
        });

        // Top Menu Actions
        mBtnMenuDots.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openLeftDrawer();
            }
        });

        // Left Action Strip: Charge Dock, Language, Dish Collection
        if (mBtnChargeDock != null) {
            mBtnChargeDock.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showAutoChargeDialog();
                }
            });
        }

        if (mBtnLanguage != null) {
            mBtnLanguage.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    hideAllContentPanels();
                    if (mPanelLanguageSelect != null)
                        mPanelLanguageSelect.setVisibility(View.VISIBLE);
                }
            });
        }

        if (mBtnLangBack != null) {
            mBtnLangBack.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    restoreCurrentActiveModePanel();
                }
            });
        }

        setupLanguageSelectionHandlers();

        if (mBtnDishCollection != null) {
            mBtnDishCollection.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchActiveMode(MODE_COLLECTION);
                }
            });
        }

        setupCollectionModeHandlers();

        if (mBtnLocationFloor != null) {
            mBtnLocationFloor.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showFloorSwitchDialog();
                }
            });
            mBtnLocationFloor.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    showQuickRelocalizeDialog();
                    return true;
                }
            });
        }

        if (mTvLocalizationStatus != null) {
            mTvLocalizationStatus.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showQuickRelocalizeDialog();
                }
            });
        }

        if (mBtnModeTray != null) {
            mBtnModeTray.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Toast.makeText(getContext(), "Chế độ giao hàng đa điểm 3 tầng", Toast.LENGTH_SHORT).show();
                }
            });
        }

        mBtnTrayFloatingBell.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                TTSPlayer.playVietnameseText("Phục vụ khách hàng", null);
            }
        });

        // Delivery Action Buttons
        mBtnSlowDelivery.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                float spd = (mSpeedWater > 0.1f) ? mSpeedWater : 0.5f;
                Log.i(TAG, "User clicked Giao hàng chậm, speed=" + spd);
                startDelivery(spd, mIsEnglish ? "Slow Delivery (Liquids/Soup)" : "Giao hàng chậm (Món nước/Súp)");
            }
        });

        mBtnFastDelivery.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                float spd = (mSpeedFast > 0.1f) ? mSpeedFast : 0.7f;
                Log.i(TAG, "User clicked Giao hàng nhanh, speed=" + spd);
                startDelivery(spd, mIsEnglish ? "Fast Delivery" : "Giao hàng nhanh");
            }
        });

        mBtnConfirmTaken.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onCustomerTakenFood();
            }
        });

        mBtnAbortDelivery.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                abortDelivery();
            }
        });

        // Drawer Actions
        mViewDrawerScrim.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeLeftDrawer();
            }
        });

        mBtnDrawerClose.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeLeftDrawer();
            }
        });

        mBtnDrawerPower.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPowerDialog();
            }
        });

        mBtnMenuReturnHome.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeLeftDrawer();
                String home = findStandbyStation();
                if (mIsEnglish) {
                    TTSPlayer.playEnglishText("Returning robot to " + home, null);
                } else {
                    TTSPlayer.playVietnameseText("Gửi robot trở về " + home, null);
                }
                mIsReturningHome = true;
                mCurrentSpeed = (mSpeedReturn > 0.1f) ? mSpeedReturn : 0.6f;
                navigateRobotTo(home);
            }
        });

        if (mBtnMenuElevatorTest != null) {
            mBtnMenuElevatorTest.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    closeLeftDrawer();
                    showMultiFloorMissionSetupDialog();
                }
            });
        }

        if (mBtnMenuElevatorConfig != null) {
            mBtnMenuElevatorConfig.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    closeLeftDrawer();
                    showElevatorConfigDialog();
                }
            });
        }

        if (mBtnMenuRelocalize != null) {
            mBtnMenuRelocalize.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    closeLeftDrawer();
                    showQuickRelocalizeDialog();
                }
            });
        }

        mBtnMenuSwitchMode.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeLeftDrawer();
                hideAllContentPanels();
                if (mPanelModeSwitch != null) {
                    mPanelModeSwitch.setVisibility(View.VISIBLE);
                }
            }
        });

        mBtnMenuSettings.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeLeftDrawer();
                hideAllContentPanels();
                if (mPanelSettings != null) {
                    mPanelSettings.setVisibility(View.VISIBLE);
                }
            }
        });

        mBtnMenuMusic.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleMusicSelection();
            }
        });

        mBtnMusicSwitch.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleMusicSelection();
            }
        });

        mBtnMenuHistory.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Toast.makeText(getContext(), "Lịch sử giao: Đã hoàn tất 12 chuyến an toàn hôm nay", Toast.LENGTH_LONG)
                        .show();
            }
        });

        // Mode Switch Screen Actions
        mBtnModeBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                restoreCurrentActiveModePanel();
            }
        });

        mModeBtnTransport.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchActiveMode(MODE_DELIVERY);
            }
        });

        mModeBtnPromo.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchActiveMode(MODE_PROMO);
            }
        });

        mModeBtnCruise.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchActiveMode(MODE_CRUISE);
            }
        });

        mModeBtnCollection.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchActiveMode(MODE_COLLECTION);
            }
        });

        // Settings Screen Actions
        mBtnSettingsBack.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                restoreCurrentActiveModePanel();
            }
        });

        if (mRowElevatorConfig != null) {
            mRowElevatorConfig.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showElevatorConfigDialog();
                }
            });
        }

        mRowSpeedFast.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSpeedFastDialog();
            }
        });

        mRowSpeedWater.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSpeedWaterDialog();
            }
        });

        mRowSpeedReturn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSpeedReturnDialog();
            }
        });

        mRowTableWaitTime.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showTableWaitTimeDialog();
            }
        });

        mRowDestCategories.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showStationsListDialog();
            }
        });

        mRowStartPoint.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Toast.makeText(getContext(), "Điểm xuất phát: Stand-by Point", Toast.LENGTH_SHORT).show();
            }
        });

        mRowStopScreenTime.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Toast.makeText(getContext(), "Thời gian dừng khi chạm màn hình: 5 giây", Toast.LENGTH_SHORT).show();
            }
        });

        mRowBroadcastInterval.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Toast.makeText(getContext(), "Khoảng thời gian phát sóng: 15 giây", Toast.LENGTH_SHORT).show();
            }
        });

        mBtnOpenDevTools.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchFragment(MainFragment.newInstance());
            }
        });

        setupCloudSettings();
    }

    private void setupCloudSettings() {
        final com.ainirobot.robotos.cloud.CloudRobotManager cloud = com.ainirobot.robotos.cloud.CloudRobotManager
                .getInstance();
        refreshCloudSettingsUI();

        mCloudStatusListener = new com.ainirobot.robotos.cloud.CloudRobotManager.CloudStatusListener() {
            @Override
            public void onConnectionStateChanged(final boolean isConnected, final String message) {
                if (getActivity() == null)
                    return;
                getActivity().runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        refreshCloudSettingsUI();
                    }
                });
            }

            @Override
            public void onPairingResult(final boolean success, final String message) {
                if (getActivity() == null)
                    return;
                getActivity().runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        refreshCloudSettingsUI();
                        Toast.makeText(getContext(), message, Toast.LENGTH_LONG).show();
                    }
                });
            }

            @Override
            public void onCommandReceived(final String command, final String parameter) {
                if (getActivity() == null)
                    return;
                getActivity().runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        handleCloudRemoteCommand(command, parameter);
                    }
                });
            }
        };

        cloud.addListener(mCloudStatusListener);

        if (mBtnTopBarCloud != null) {
            mBtnTopBarCloud.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showCloudPairingDialog();
                }
            });
        }

        if (mBtnMenuCloud != null) {
            mBtnMenuCloud.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    closeLeftDrawer();
                    showCloudPairingDialog();
                }
            });
        }

        if (mBtnCloudPair != null) {
            mBtnCloudPair.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showCloudPairingDialog();
                }
            });
        }

        if (mBtnCloudUnpair != null) {
            mBtnCloudUnpair.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    new android.app.AlertDialog.Builder(getContext(), android.app.AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                            .setTitle("Hủy ghép nối Cloud")
                            .setMessage("Bạn có chắc chắn muốn hủy kết nối robot khỏi Cloud Server?")
                            .setPositiveButton("HỦY KẾT NỐI", new DialogInterface.OnClickListener() {
                                @Override
                                public void onClick(DialogInterface d, int which) {
                                    cloud.unpair();
                                    refreshCloudSettingsUI();
                                    Toast.makeText(getContext(), "Đã hủy ghép nối Cloud Server", Toast.LENGTH_SHORT)
                                            .show();
                                }
                            })
                            .setNegativeButton("ĐÓNG", null)
                            .show();
                }
            });
        }
    }

    private void refreshCloudSettingsUI() {
        final com.ainirobot.robotos.cloud.CloudRobotManager cloud = com.ainirobot.robotos.cloud.CloudRobotManager
                .getInstance();
        boolean isPaired = cloud.isPaired();
        boolean isConnected = cloud.isConnected();

        // 1. Top Bar Cloud Badge Button (hide when connected to keep header clean)
        if (mBtnTopBarCloud != null) {
            mBtnTopBarCloud.setVisibility(isConnected ? View.GONE : View.VISIBLE);
        }
        if (mTvTopBarCloudStatus != null) {
            if (isConnected) {
                mTvTopBarCloudStatus.setText("");
            } else if (isPaired) {
                mTvTopBarCloudStatus.setText("🟡 Đang kết nối...");
                mTvTopBarCloudStatus.setTextColor(Color.parseColor("#FBBF24"));
            } else {
                mTvTopBarCloudStatus.setText("☁️ Ghép nối Cloud");
                mTvTopBarCloudStatus.setTextColor(Color.parseColor("#38BDF8"));
            }
        }

        // 2. Left Drawer Menu Cloud Item
        if (mTvMenuCloudStatus != null) {
            if (isConnected) {
                mTvMenuCloudStatus.setText("🟢 Đã kết nối");
                mTvMenuCloudStatus.setTextColor(Color.parseColor("#10B981"));
            } else if (isPaired) {
                mTvMenuCloudStatus.setText("🟡 Đang kết nối...");
                mTvMenuCloudStatus.setTextColor(Color.parseColor("#FBBF24"));
            } else {
                mTvMenuCloudStatus.setText("Chưa kết nối");
                mTvMenuCloudStatus.setTextColor(Color.parseColor("#F87171"));
            }
        }

        if (mTvCloudConnectionBadge != null) {
            if (isConnected) {
                mTvCloudConnectionBadge.setText("🟢 Đã kết nối Cloud");
                mTvCloudConnectionBadge.setTextColor(Color.parseColor("#10B981"));
            } else if (isPaired) {
                mTvCloudConnectionBadge.setText("🟡 Đang kết nối lại...");
                mTvCloudConnectionBadge.setTextColor(Color.parseColor("#FBBF24"));
            } else {
                mTvCloudConnectionBadge.setText("🔴 Chưa kết nối");
                mTvCloudConnectionBadge.setTextColor(Color.parseColor("#F87171"));
            }
        }

        if (mTvCloudSiteInfo != null) {
            if (isPaired) {
                mTvCloudSiteInfo.setText("🏢 Chi nhánh: " + cloud.getOrgName() + " • " + cloud.getSiteName());
                mTvCloudSiteInfo.setTextColor(Color.parseColor("#38BDF8"));
            } else {
                mTvCloudSiteInfo.setText("🏢 Chi nhánh: Chưa ghép nối");
                mTvCloudSiteInfo.setTextColor(Color.parseColor("#94A3B8"));
            }
        }

        if (mTvCloudRobotId != null) {
            mTvCloudRobotId.setText("🤖 Robot ID: " + cloud.getRobotId());
        }

        if (mTvCloudServerUrl != null) {
            mTvCloudServerUrl.setText(cloud.getServerWsUrl());
        }

        if (mBtnCloudUnpair != null) {
            mBtnCloudUnpair.setVisibility(isPaired ? View.VISIBLE : View.GONE);
        }

        if (mBtnCloudPair != null) {
            mBtnCloudPair.setText(isPaired ? "🔄 Ghép nối lại (Mã mới)" : "🔗 Ghép nối Cloud từ xa");
        }
    }

    private void showCloudPairingDialog() {
        final com.ainirobot.robotos.cloud.CloudRobotManager cloud = com.ainirobot.robotos.cloud.CloudRobotManager
                .getInstance();
        final Dialog dialog = new Dialog(getContext(), android.app.AlertDialog.THEME_DEVICE_DEFAULT_DARK);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_cloud_pairing);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int w = (int) (getResources().getDisplayMetrics().widthPixels * 0.90f);
            dialog.getWindow().setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT);
        }

        final EditText etUrl = dialog.findViewById(R.id.et_cloud_server_url);
        final EditText etCode = dialog.findViewById(R.id.et_pairing_code);
        final ProgressBar pbLoading = dialog.findViewById(R.id.pb_pairing_loading);
        final TextView tvStatus = dialog.findViewById(R.id.tv_pairing_status);
        final Button btnCancel = dialog.findViewById(R.id.btn_cancel_pairing);
        final Button btnConfirm = dialog.findViewById(R.id.btn_confirm_pairing);
        final Button btnAutoGetCode = dialog.findViewById(R.id.btn_auto_get_code);
        final Button btnQuickConnect = dialog.findViewById(R.id.btn_quick_connect);
        final TextView chipPublic = dialog.findViewById(R.id.chip_ws_public);
        final TextView chipLocal = dialog.findViewById(R.id.chip_ws_local);

        if (etUrl != null) {
            String currentUrl = cloud.getServerWsUrl();
            if (TextUtils.isEmpty(currentUrl)) {
                currentUrl = "ws://192.168.0.123:5050/ws/robot";
            }
            etUrl.setText(currentUrl);
        }

        if (chipPublic != null && etUrl != null) {
            chipPublic.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    etUrl.setText("ws://171.224.241.25:5050/ws/robot");
                    chipPublic.setTextColor(Color.parseColor("#38BDF8"));
                    if (chipLocal != null)
                        chipLocal.setTextColor(Color.parseColor("#94A3B8"));
                }
            });
        }

        if (chipLocal != null && etUrl != null) {
            chipLocal.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    etUrl.setText("ws://192.168.0.123:5050/ws/robot");
                    chipLocal.setTextColor(Color.parseColor("#38BDF8"));
                    if (chipPublic != null)
                        chipPublic.setTextColor(Color.parseColor("#94A3B8"));
                }
            });
        }

        if (btnAutoGetCode != null) {
            btnAutoGetCode.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    final String url = etUrl != null ? etUrl.getText().toString().trim() : "";
                    if (pbLoading != null)
                        pbLoading.setVisibility(View.VISIBLE);
                    if (tvStatus != null) {
                        tvStatus.setVisibility(View.VISIBLE);
                        tvStatus.setText("Đang yêu cầu Cloud cấp mã 6 số...");
                        tvStatus.setTextColor(Color.parseColor("#38BDF8"));
                    }
                    btnAutoGetCode.setEnabled(false);
                    btnConfirm.setEnabled(false);

                    cloud.requestPairCodeFromCloud(url,
                            new com.ainirobot.robotos.cloud.CloudRobotManager.GetCodeCallback() {
                                @Override
                                public void onSuccess(final String pairCode, final String serverWsUrl) {
                                    if (getActivity() == null)
                                        return;
                                    getActivity().runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (etCode != null)
                                                etCode.setText(pairCode);
                                            if (tvStatus != null) {
                                                tvStatus.setText("Đã nhận mã: " + pairCode + ". Đang kết nối...");
                                                tvStatus.setTextColor(Color.parseColor("#10B981"));
                                            }
                                            btnAutoGetCode.setEnabled(true);
                                            btnConfirm.setEnabled(true);
                                            // Automatically trigger pairing with the received code
                                            btnConfirm.performClick();
                                        }
                                    });
                                }

                                @Override
                                public void onError(final String error) {
                                    if (getActivity() == null)
                                        return;
                                    getActivity().runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (pbLoading != null)
                                                pbLoading.setVisibility(View.GONE);
                                            btnAutoGetCode.setEnabled(true);
                                            btnConfirm.setEnabled(true);
                                            if (tvStatus != null) {
                                                tvStatus.setText(
                                                        "Lỗi lấy mã: " + error + ". Hãy kiểm tra địa chỉ [🏠 LAN]");
                                                tvStatus.setTextColor(Color.parseColor("#F87171"));
                                            }
                                        }
                                    });
                                }
                            });
                }
            });
        }

        if (btnQuickConnect != null) {
            btnQuickConnect.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    final String url = etUrl != null ? etUrl.getText().toString().trim() : "";
                    if (pbLoading != null)
                        pbLoading.setVisibility(View.VISIBLE);
                    if (tvStatus != null) {
                        tvStatus.setVisibility(View.VISIBLE);
                        tvStatus.setText("Đang kết nối nhanh tới Cloud...");
                        tvStatus.setTextColor(Color.parseColor("#38BDF8"));
                    }
                    btnQuickConnect.setEnabled(false);
                    btnConfirm.setEnabled(false);

                    cloud.quickConnectToCloud(url, new com.ainirobot.robotos.cloud.CloudRobotManager.PairingCallback() {
                        @Override
                        public void onResult(final boolean success, final String message) {
                            if (getActivity() == null)
                                return;
                            getActivity().runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    if (pbLoading != null)
                                        pbLoading.setVisibility(View.GONE);
                                    btnQuickConnect.setEnabled(true);
                                    btnConfirm.setEnabled(true);
                                    if (success) {
                                        if (tvStatus != null) {
                                            tvStatus.setText("Đã kết nối thành công!");
                                            tvStatus.setTextColor(Color.parseColor("#10B981"));
                                        }
                                        refreshCloudSettingsUI();
                                        mHandler.postDelayed(new Runnable() {
                                            @Override
                                            public void run() {
                                                try {
                                                    dialog.dismiss();
                                                } catch (Throwable ignored) {
                                                }
                                            }
                                        }, 1200);
                                    } else {
                                        if (tvStatus != null) {
                                            tvStatus.setText("Thất bại: " + message);
                                            tvStatus.setTextColor(Color.parseColor("#F87171"));
                                        }
                                    }
                                }
                            });
                        }
                    });
                }
            });
        }

        btnCancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });

        btnConfirm.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String url = etUrl != null ? etUrl.getText().toString().trim() : "";
                String code = etCode != null ? etCode.getText().toString().trim() : "";

                if (TextUtils.isEmpty(code)) {
                    if (tvStatus != null) {
                        tvStatus.setVisibility(View.VISIBLE);
                        tvStatus.setText("Vui lòng nhập mã ghép nối 6 chữ số!");
                        tvStatus.setTextColor(Color.parseColor("#F87171"));
                    }
                    return;
                }

                if (pbLoading != null)
                    pbLoading.setVisibility(View.VISIBLE);
                if (tvStatus != null) {
                    tvStatus.setVisibility(View.VISIBLE);
                    tvStatus.setText("Đang gửi yêu cầu ghép nối lên Cloud...");
                    tvStatus.setTextColor(Color.parseColor("#38BDF8"));
                }
                btnConfirm.setEnabled(false);

                cloud.pairWithCloud(url, code, new com.ainirobot.robotos.cloud.CloudRobotManager.PairingCallback() {
                    @Override
                    public void onResult(final boolean success, final String message) {
                        if (getActivity() == null)
                            return;
                        getActivity().runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (pbLoading != null)
                                    pbLoading.setVisibility(View.GONE);
                                btnConfirm.setEnabled(true);
                                if (success) {
                                    if (tvStatus != null) {
                                        tvStatus.setText("Ghép nối thành công!");
                                        tvStatus.setTextColor(Color.parseColor("#10B981"));
                                    }
                                    refreshCloudSettingsUI();
                                    mHandler.postDelayed(new Runnable() {
                                        @Override
                                        public void run() {
                                            try {
                                                dialog.dismiss();
                                            } catch (Throwable ignored) {
                                            }
                                        }
                                    }, 1200);
                                } else {
                                    if (tvStatus != null) {
                                        tvStatus.setText("Thất bại: " + message);
                                        tvStatus.setTextColor(Color.parseColor("#F87171"));
                                    }
                                }
                            }
                        });
                    }
                });
            }
        });

        dialog.show();
    }

    private void handleCloudRemoteCommand(String command, String parameter) {
        if (TextUtils.isEmpty(command))
            return;
        Log.i(TAG, "Executing Cloud Remote Command: " + command + " param: " + parameter);
        try {
            switch (command.toUpperCase()) {
                case "NAVIGATE":
                case "GOTO":
                    if (!TextUtils.isEmpty(parameter)) {
                        String targetPlace = parameter.trim();
                        Double coordX = null;
                        Double coordY = null;
                        Float coordTheta = null;
                        if (targetPlace.startsWith("{") && targetPlace.endsWith("}")) {
                            try {
                                org.json.JSONObject json = new org.json.JSONObject(targetPlace);
                                if (json.has("destination"))
                                    targetPlace = json.getString("destination");
                                else if (json.has("name"))
                                    targetPlace = json.getString("name");
                                if (json.has("x") && json.has("y") && !json.isNull("x") && !json.isNull("y")) {
                                    coordX = json.getDouble("x");
                                    coordY = json.getDouble("y");
                                    if (json.has("theta") && !json.isNull("theta")) {
                                        coordTheta = (float) json.getDouble("theta");
                                    }
                                }
                            } catch (Throwable ignored) {
                            }
                        }
                        final String finalTarget = targetPlace;
                        final Double finalX = coordX;
                        final Double finalY = coordY;
                        final Float finalTheta = coordTheta;
                        cancelStandbyIdleTimer();
                        mIsReturningHome = false;
                        mIsDelivering = false;
                        mIsCruising = false;
                        mIsMultiDelivering = false;
                        Toast.makeText(getContext(), "Lệnh Cloud: Đi tới " + finalTarget, Toast.LENGTH_SHORT)
                                .show();
                        ensureCruiseLeftChargingPileIfNeeded(new Runnable() {
                            @Override
                            public void run() {
                                boolean isGenericCoordName = TextUtils.isEmpty(finalTarget)
                                        || finalTarget.startsWith("Điểm")
                                        || finalTarget.startsWith("Tọa độ")
                                        || finalTarget.startsWith("Point");
                                if (finalX != null && finalY != null && isGenericCoordName) {
                                    startPoseNavigation(finalTarget, finalX.floatValue(), finalY.floatValue(),
                                            finalTheta, false, new Runnable() {
                                                @Override
                                                public void run() {
                                                    onArrivedAtDestination();
                                                }
                                            });
                                } else {
                                    navigateRobotTo(finalTarget);
                                }
                            }
                        });
                    }
                    break;
                case "GET_MAP":
                case "REQUEST_MAP":
                case "SYNC_MAP":
                    Toast.makeText(getContext(), "🗺️ Đang đồng bộ bản đồ lên Cloud...", Toast.LENGTH_SHORT).show();
                    com.ainirobot.robotos.cloud.CloudRobotManager.getInstance().uploadStationsToCloud(parameter);
                    com.ainirobot.robotos.cloud.CloudRobotManager.getInstance().uploadCurrentMapToCloud(parameter);
                    break;
                case "GET_STATIONS":
                case "SYNC_STATIONS":
                    com.ainirobot.robotos.cloud.CloudRobotManager.getInstance().uploadStationsToCloud(parameter);
                    break;
                case "ELEVATOR_FLOOR_CONFIG":
                    refreshFloorTabsUi();
                    updateElevatorConfigStatusUi();
                    Toast.makeText(getContext(), "✅ Đã đồng bộ cấu hình tầng thang máy từ Cloud!", Toast.LENGTH_SHORT).show();
                    break;
                case "RETURN_HOME":
                case "CHARGE":
                case "START_CHARGE":
                    cancelStandbyIdleTimer();
                    mIsDelivering = false;
                    mIsCruising = false;
                    mIsMultiDelivering = false;
                    Toast.makeText(getContext(), "Lệnh Cloud: Quay về trạm sạc", Toast.LENGTH_SHORT).show();
                    returnToChargingStationFromCloud();
                    break;
                case "EMERGENCY_STOP":
                    mIsMultiDelivering = false;
                    Toast.makeText(getContext(), "Lệnh Cloud: DỪNG KHẨN CẤP", Toast.LENGTH_LONG).show();
                    try {
                        RobotApi.getInstance().stopNavigation(0);
                        RobotApi.getInstance().stopMove(0, null);
                    } catch (Throwable ignored) {
                    }
                    break;
                case "RESUME":
                    Toast.makeText(getContext(), "Lệnh Cloud: TIẾP TỤC HÀNH TRÌNH", Toast.LENGTH_SHORT).show();
                    if (mIsCruisePaused) {
                        toggleCruisePauseResume();
                    }
                    break;
                case "TTS":
                case "SPEAK":
                    if (!TextUtils.isEmpty(parameter)) {
                        TTSPlayer.playVietnameseText(parameter, null);
                    }
                    break;
                case "SET_SPEED":
                    if (!TextUtils.isEmpty(parameter)) {
                        try {
                            float spd = Float.parseFloat(parameter.trim());
                            spd = Math.max(0.2f, Math.min(1.2f, spd));
                            mCruiseSpeed = spd;
                            mSpeedReturn = spd;
                            if (RobotApi.getInstance().isApiConnectedService()) {
                                RobotApi.getInstance().setLineSpeed(0, String.format(Locale.US, "%.1f", spd), null);
                            }
                            Toast.makeText(getContext(), "🏃 Đã đặt tốc độ: " + spd + " m/s", Toast.LENGTH_SHORT).show();
                        } catch (Throwable ignored) {}
                    }
                    break;
                case "SET_VOLUME":
                    if (!TextUtils.isEmpty(parameter)) {
                        try {
                            int pct = Math.max(0, Math.min(100, Integer.parseInt(parameter.trim())));
                            if (getContext() != null) {
                                android.media.AudioManager am = (android.media.AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
                                if (am != null) {
                                    int maxVol = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
                                    int targetVol = Math.round((pct / 100f) * maxVol);
                                    am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, targetVol, 0);
                                    Toast.makeText(getContext(), "🔈 Đã đặt âm lượng: " + pct + "%", Toast.LENGTH_SHORT).show();
                                }
                            }
                        } catch (Throwable ignored) {}
                    }
                    break;
                case "MULTI_DELIVERY":
                    handleCloudMultiDelivery(parameter);
                    break;
                case "START_CRUISE":
                case "START_PATROL":
                    if (!TextUtils.isEmpty(parameter)) {
                        try {
                            org.json.JSONObject json = new org.json.JSONObject(parameter);
                            String routeName = json.optString("routeName", "Tuyến Cloud");
                            int loops = json.optInt("loops", 1);
                            int dwellSec = json.optInt("dwellSeconds", 3);
                            double speed = json.optDouble("speed", 0.6);
                            org.json.JSONArray arr = json.optJSONArray("points");
                            java.util.List<String> pts = new java.util.ArrayList<>();
                            if (arr != null) {
                                for (int i = 0; i < arr.length(); i++) {
                                    String p = arr.optString(i, "");
                                    if (!TextUtils.isEmpty(p)) pts.add(p);
                                }
                            }
                            if (pts.isEmpty()) {
                                Toast.makeText(getContext(), "⚠️ Tuyến tuần tra từ Cloud không có điểm dừng", Toast.LENGTH_SHORT).show();
                                break;
                            }
                            mCruiseSelectedStations.clear();
                            mCruiseSelectedStations.addAll(pts);
                            mCruiseTotalLoops = loops;
                            mCruiseDwellTimeSec = Math.max(0, dwellSec);
                            mCruiseSpeed = (float) Math.max(0.2, Math.min(1.2, speed > 0 ? speed : 0.6));
                            Toast.makeText(getContext(), "🚢 Bắt đầu tuần tra từ Cloud: " + routeName, Toast.LENGTH_SHORT).show();
                            startCruiseProcess();
                        } catch (Throwable t) {
                            Log.e(TAG, "START_CRUISE parse error: " + t.getMessage());
                        }
                    }
                    break;
                case "STOP_CRUISE":
                case "STOP_PATROL":
                    Toast.makeText(getContext(), "⏹️ Dừng tuần tra theo lệnh Cloud", Toast.LENGTH_SHORT).show();
                    stopCruiseAndReturnHome();
                    break;
                case "REBOOT_APP":
                    try {
                        Intent i = getContext().getPackageManager()
                                .getLaunchIntentForPackage(getContext().getPackageName());
                        if (i != null) {
                            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
                            startActivity(i);
                        }
                    } catch (Throwable ignored) {
                    }
                    break;
            }
        } catch (Throwable t) {
            Log.e(TAG, "Error executing cloud command: " + t.getMessage(), t);
        }
    }

    private void updateClock() {
        SimpleDateFormat sdf = new SimpleDateFormat("HH:mm", Locale.getDefault());
        String timeStr = sdf.format(new Date());
        if (mTvClockTime != null)
            mTvClockTime.setText(timeStr);
        if (mTvLangClock != null)
            mTvLangClock.setText(timeStr);
        if (mTvCollectionClock != null)
            mTvCollectionClock.setText(timeStr);
    }

    @Override
    public void onResume() {
        super.onResume();
        // Đảm bảo radar LiDAR luôn ở trạng thái mở và sẵn sàng hoạt động
        try {
            if (RobotApi.getInstance().isApiConnectedService()) {
                RobotApi.getInstance().updateRadarStatus(0, true, null);
            }
        } catch (Throwable ignored) {
        }
        initEmergencyListener();
        updateClock();
        updateBatteryStatus();
        checkAndSyncCurrentMap();
        refreshFloorTabsUi();
        loadStationsFromMap();
        refreshCloudSettingsUI();
    }

    private void checkAndSyncCurrentMap() {
        checkAndSyncCurrentMap(false, 0);
    }

    private void checkAndSyncCurrentMap(final boolean forceReload) {
        checkAndSyncCurrentMap(forceReload, 0);
    }

    private void checkAndSyncCurrentMap(final boolean forceReload, final int retryCount) {
        try {
            if (RobotApi.getInstance().isApiConnectedService()) {
                RobotApi.getInstance().getMapName(0, new com.ainirobot.coreservice.client.listener.CommandListener() {
                    @Override
                    public void onResult(int result, String message, String extraData) {
                        if (!TextUtils.isEmpty(message)) {
                            final String prevMap = mCurrentMap;
                            boolean changed = !message.equalsIgnoreCase(mCurrentMap);
                            if (changed || forceReload || !mHasUserSelectedFloorTab) {
                                Log.i(TAG, "CoreService active map synced: " + message);
                                mCurrentMap = message;
                                if (!mHasUserSelectedFloorTab
                                        || TextUtils.isEmpty(mSelectedFloorMap)
                                        || mSelectedFloorMap.equalsIgnoreCase(prevMap)
                                        || forceReload) {
                                    mSelectedFloorMap = message;
                                    mSelectedFloorLabel = "";
                                }
                                RobotMapManager.setCurrentMapName(message);
                                if (GlobalData.getInstance() != null) {
                                    GlobalData.getInstance().setCurrentMapName(message);
                                }
                                if (getActivity() != null) {
                                    getActivity().runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            refreshFloorTabsUi();
                                            loadStationsFromMap();
                                            if (getContext() != null && forceReload) {
                                                Toast.makeText(getContext(),
                                                        (mIsEnglish ? "Active map: " : "Bản đồ hiện tại: ")
                                                                + mCurrentMap,
                                                        Toast.LENGTH_SHORT).show();
                                            }
                                        }
                                    });
                                }
                            }
                        } else if (retryCount < 10) {
                            mHandler.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (isAdded()) {
                                        checkAndSyncCurrentMap(forceReload, retryCount + 1);
                                    }
                                }
                            }, 800);
                        }
                    }
                });
            } else {
                if (forceReload) {
                    refreshFloorTabsUi();
                    loadStationsFromMap();
                }
                if (retryCount < 10) {
                    mHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (isAdded()) {
                                checkAndSyncCurrentMap(forceReload, retryCount + 1);
                            }
                        }
                    }, 800);
                }
            }
        } catch (Throwable ignored) {
            if (forceReload) {
                refreshFloorTabsUi();
                loadStationsFromMap();
            }
        }
    }

    private void showMapSelectionDialog() {
        if (getContext() == null)
            return;
        final List<String> maps = RobotMapManager.getAvailableMapList();
        if (maps == null || maps.isEmpty()) {
            Toast.makeText(getContext(), "Không tìm thấy danh sách bản đồ trong /sdcard/robot/map", Toast.LENGTH_SHORT)
                    .show();
            return;
        }
        final String[] mapArray = maps.toArray(new String[0]);
        int selectedIndex = -1;
        for (int i = 0; i < mapArray.length; i++) {
            if (mapArray[i].equalsIgnoreCase(mCurrentMap)) {
                selectedIndex = i;
                break;
            }
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(getContext(),
                android.R.style.Theme_DeviceDefault_Light_Dialog_Alert);
        builder.setTitle(mIsEnglish ? "Select Robot Map (Tap to switch)" : "Chọn Bản Đồ Cho Robot (Bấm để đổi)");
        builder.setSingleChoiceItems(mapArray, selectedIndex, new DialogInterface.OnClickListener() {
            @Override
            public void onClick(DialogInterface dialog, int which) {
                final String chosenMap = mapArray[which];
                dialog.dismiss();
                Toast.makeText(getContext(), "Đang đổi sang bản đồ: " + chosenMap, Toast.LENGTH_SHORT).show();
                RobotMapManager.switchMap(chosenMap, new CommandListener() {
                    @Override
                    public void onResult(int result, String message) {
                        if (getActivity() != null) {
                            getActivity().runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    mCurrentMap = chosenMap;
                                    if (GlobalData.getInstance() != null) {
                                        GlobalData.getInstance().setCurrentMapName(chosenMap);
                                    }
                                    loadStationsFromMap();
                                    Toast.makeText(getContext(), "Đã chuyển sang bản đồ: " + chosenMap,
                                            Toast.LENGTH_SHORT).show();
                                }
                            });
                        }
                    }
                });
            }
        });
        builder.setNegativeButton(mIsEnglish ? "Cancel" : "Hủy", null);
        builder.show();
    }

    private void updateBatteryStatus() {
        if (mTvBatteryPill == null || getContext() == null)
            return;
        int level = -1;
        boolean isCharging = false;

        // 1. Android BatteryManager / Sticky Intent
        try {
            Context ctx = getContext();
            if (ctx != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                    BatteryManager bm = (BatteryManager) ctx.getSystemService(Context.BATTERY_SERVICE);
                    if (bm != null) {
                        int cap = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
                        if (cap > 0 && cap <= 100) {
                            level = cap;
                        }
                    }
                }
                IntentFilter ifilter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
                Intent bStatus = ctx.registerReceiver(null, ifilter);
                if (bStatus != null) {
                    int status = bStatus.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                    isCharging = (status == BatteryManager.BATTERY_STATUS_CHARGING ||
                            status == BatteryManager.BATTERY_STATUS_FULL);
                    int rawLevel = bStatus.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                    int scale = bStatus.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
                    if (rawLevel >= 0 && scale > 0) {
                        level = (int) ((rawLevel / (float) scale) * 100);
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        // 2. OrionStar RobotSettingApi
        try {
            String bStr = RobotSettingApi.getInstance().getRobotString(Definition.ROBOT_SETTINGS_BATTERY_INFO);
            if (!TextUtils.isEmpty(bStr)) {
                String digits = bStr.replaceAll("[^0-9]", "");
                if (!TextUtils.isEmpty(digits)) {
                    int robotBat = Integer.parseInt(digits);
                    if (robotBat > 0 && robotBat <= 100) {
                        level = robotBat;
                    }
                }
            }
        } catch (Throwable ignored) {
        }

        if (level >= 0) {
            final String icon = isCharging ? "⚡ " : "🔋 ";
            final String text = icon + level + "%";
            final int color;
            if (level <= 20) {
                color = 0xFFEF4444; // Red
            } else if (level <= 40) {
                color = 0xFFF59E0B; // Amber
            } else {
                color = 0xFFFFFFFF; // Clean White like original OrionStar Lucki
            }
            if (getActivity() != null) {
                getActivity().runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (mTvBatteryPill != null) {
                            mTvBatteryPill.setText(text);
                            mTvBatteryPill.setTextColor(color);
                        }
                        if (mTvLangBattery != null) {
                            mTvLangBattery.setText(text);
                            mTvLangBattery.setTextColor(color);
                        }
                        if (mTvCollectionBattery != null) {
                            mTvCollectionBattery.setText(text);
                            mTvCollectionBattery.setTextColor(color);
                        }
                    }
                });
            } else {
                if (mTvBatteryPill != null) {
                    mTvBatteryPill.setText(text);
                    mTvBatteryPill.setTextColor(color);
                }
                if (mTvLangBattery != null) {
                    mTvLangBattery.setText(text);
                    mTvLangBattery.setTextColor(color);
                }
                if (mTvCollectionBattery != null) {
                    mTvCollectionBattery.setText(text);
                    mTvCollectionBattery.setTextColor(color);
                }
            }
        }
    }

    private boolean isSameMap(String map1, String map2) {
        if (TextUtils.isEmpty(map1) || TextUtils.isEmpty(map2))
            return true;
        if (map1.equalsIgnoreCase(map2))
            return true;
        return RobotMapManager.canonicalize(map1).equals(RobotMapManager.canonicalize(map2)) ||
                RobotMapManager.normalizeMapName(map1).equalsIgnoreCase(RobotMapManager.normalizeMapName(map2));
    }

    private void refreshTrayShelvesUi() {
        // TẦNG 1
        boolean a1 = (mActiveTray == 1);
        if (mTraySlots[0].hasDestination()) {
            mShelfTray1.setBackgroundResource(R.drawable.bg_tray_shelf_filled);
            String label1 = mTraySlots[0].destination;
            if (!TextUtils.isEmpty(mTraySlots[0].targetFloorLabel)
                    && !isSameMap(mTraySlots[0].targetMap, mCurrentMap)) {
                label1 = "[" + mTraySlots[0].targetFloorLabel + "] " + label1;
            }
            mTvTray1Status.setText(label1);
            mTvTray1Status.setTextColor(0xFFFFFFFF);
            mBtnClearTray1.setVisibility(View.VISIBLE);
        } else {
            mShelfTray1.setBackgroundResource(a1 ? R.drawable.bg_tray_shelf_active : R.drawable.bg_tray_shelf_normal);
            mTvTray1Status.setText(a1 ? (mIsEnglish ? "Please select" : "Xin hãy lựa chọn")
                    : (mIsEnglish ? "Please select" : "Xin hãy lựa chọn"));
            mTvTray1Status.setTextColor(a1 ? 0xFFFFFFFF : 0xFFBAE6FD);
            mBtnClearTray1.setVisibility(View.GONE);
        }

        // TẦNG 2
        boolean a2 = (mActiveTray == 2);
        if (mTraySlots[1].hasDestination()) {
            mShelfTray2.setBackgroundResource(R.drawable.bg_tray_shelf_filled);
            String label2 = mTraySlots[1].destination;
            if (!TextUtils.isEmpty(mTraySlots[1].targetFloorLabel)
                    && !isSameMap(mTraySlots[1].targetMap, mCurrentMap)) {
                label2 = "[" + mTraySlots[1].targetFloorLabel + "] " + label2;
            }
            mTvTray2Status.setText(label2);
            mTvTray2Status.setTextColor(0xFFFFFFFF);
            mBtnClearTray2.setVisibility(View.VISIBLE);
        } else {
            mShelfTray2.setBackgroundResource(a2 ? R.drawable.bg_tray_shelf_active : R.drawable.bg_tray_shelf_normal);
            mTvTray2Status.setText(a2 ? (mIsEnglish ? "Please select" : "Xin hãy lựa chọn")
                    : (mIsEnglish ? "Tray 2 Tap to add" : "tầng2 Nhấn để thêm"));
            mTvTray2Status.setTextColor(a2 ? 0xFFFFFFFF : 0xFFBAE6FD);
            mBtnClearTray2.setVisibility(View.GONE);
        }

        // TẦNG 3
        boolean a3 = (mActiveTray == 3);
        if (mTraySlots[2].hasDestination()) {
            mShelfTray3.setBackgroundResource(R.drawable.bg_tray_shelf_filled);
            String label3 = mTraySlots[2].destination;
            if (!TextUtils.isEmpty(mTraySlots[2].targetFloorLabel)
                    && !isSameMap(mTraySlots[2].targetMap, mCurrentMap)) {
                label3 = "[" + mTraySlots[2].targetFloorLabel + "] " + label3;
            }
            mTvTray3Status.setText(label3);
            mTvTray3Status.setTextColor(0xFFFFFFFF);
            mBtnClearTray3.setVisibility(View.VISIBLE);
        } else {
            mShelfTray3.setBackgroundResource(a3 ? R.drawable.bg_tray_shelf_active : R.drawable.bg_tray_shelf_normal);
            mTvTray3Status.setText(a3 ? (mIsEnglish ? "Please select" : "Xin hãy lựa chọn")
                    : (mIsEnglish ? "Tray 3 Tap to add" : "tầng3 Nhấn để thêm"));
            mTvTray3Status.setTextColor(a3 ? 0xFFFFFFFF : 0xFFBAE6FD);
            mBtnClearTray3.setVisibility(View.GONE);
        }
    }

    private boolean isDeliveryDestination(String name) {
        if (TextUtils.isEmpty(name))
            return false;
        String lower = name.trim().toLowerCase(Locale.ROOT);

        // 1. Loại trừ các điểm sạc (charging, charge, pole, sạc, dock)
        if (lower.contains("charg") || lower.contains("sạc") || lower.contains("pile") || lower.contains("dock")) {
            return false;
        }

        // 2. Loại trừ các điểm chọn món, lấy món, bếp, quầy order
        if (lower.contains("chọn món") || lower.contains("chon mon") ||
                lower.contains("lấy món") || lower.contains("lay mon") ||
                lower.contains("order") || lower.contains("bếp") ||
                lower.contains("kitchen") || lower.contains("quầy") ||
                lower.contains("bar") || lower.contains("nhận món") ||
                lower.contains("nhan mon")) {
            return false;
        }

        // 3. Loại trừ các điểm kỹ thuật hệ thống (thang máy, positioning...)
        if (lower.contains("chotm") || lower.contains("trongtm") ||
                lower.contains("chờ thang") || lower.contains("trong thang") ||
                lower.contains("chothang") || lower.contains("trongthang") ||
                lower.contains("thangmay") || lower.contains("thang máy") ||
                lower.contains("chờ tm") || lower.contains("trong tm") ||
                lower.contains("position") || lower.contains("positioning") ||
                lower.contains("cột định vị") || lower.contains("cot dinh vi") ||
                lower.contains("locate point") || lower.contains("elevator")) {
            return false;
        }

        // Giữ lại: Điểm chờ (Stand-by Point) và tất cả các điểm bàn (cafe, phòng họp,
        // tivi, Bàn 1..n)
        return true;
    }

    private static class FloorTabItem {
        String label;
        String mapName;
        boolean isCurrent;

        FloorTabItem(String label, String mapName, boolean isCurrent) {
            this.label = label;
            this.mapName = mapName;
            this.isCurrent = isCurrent;
        }
    }

    private void refreshFloorTabsUi() {
        if (mContainerFloorTabs == null || getContext() == null)
            return;
        mContainerFloorTabs.removeAllViews();

        try {
            String active = RobotMapManager.getCurrentMapName();
            if (!TextUtils.isEmpty(active)) {
                mCurrentMap = active;
            }

            List<RobotMapManager.FloorItem> configuredFloors = RobotMapManager.getFloorConfigs();
            List<FloorTabItem> tabList = new ArrayList<>();

            // 1. Tìm thông tin tầng của bản đồ đang hoạt động (mCurrentMap)
            RobotMapManager.FloorItem currentFloorCfg = null;
            if (configuredFloors != null && !configuredFloors.isEmpty()) {
                for (RobotMapManager.FloorItem fi : configuredFloors) {
                    if (!TextUtils.isEmpty(fi.mapName) && !TextUtils.isEmpty(mCurrentMap)
                            && (RobotMapManager.canonicalize(fi.mapName)
                                    .equals(RobotMapManager.canonicalize(mCurrentMap)) ||
                                    RobotMapManager.normalizeMapName(fi.mapName)
                                            .equalsIgnoreCase(RobotMapManager.normalizeMapName(mCurrentMap))
                                    ||
                                    fi.mapName.equalsIgnoreCase(mCurrentMap))) {
                        currentFloorCfg = fi;
                        break;
                    }
                }
            }

            // 2. LUÔN HIỂN THỊ TẦNG HIỆN TẠI TRƯỚC TIÊN (INDEX 0)
            String currentFloorTitle;
            if (currentFloorCfg != null && !TextUtils.isEmpty(currentFloorCfg.floorLabel)) {
                currentFloorTitle = currentFloorCfg.floorLabel + " (Hiện tại)";
            } else {
                currentFloorTitle = getFriendlyFloorLabel(mCurrentMap) + " (Hiện tại)";
            }
            tabList.add(new FloorTabItem(currentFloorTitle, mCurrentMap, true));

            // 3. Thêm các tầng còn lại theo cấu hình thang máy
            if (configuredFloors != null) {
                for (RobotMapManager.FloorItem fi : configuredFloors) {
                    if (currentFloorCfg != null && fi == currentFloorCfg) {
                        continue;
                    }
                    if (!TextUtils.isEmpty(fi.mapName) && !TextUtils.isEmpty(mCurrentMap) &&
                            RobotMapManager.canonicalize(fi.mapName)
                                    .equals(RobotMapManager.canonicalize(mCurrentMap))) {
                        continue;
                    }
                    tabList.add(new FloorTabItem(fi.floorLabel, fi.mapName, false));
                }
            }

            // 4. Dự phòng nếu chưa có cấu hình: hiển thị các map có trên máy
            if (configuredFloors == null || configuredFloors.isEmpty()) {
                List<String> allMaps = RobotMapManager.getAvailableMapList();
                for (String m : allMaps) {
                    if (!TextUtils.isEmpty(mCurrentMap) &&
                            RobotMapManager.canonicalize(m).equals(RobotMapManager.canonicalize(mCurrentMap))) {
                        continue;
                    }
                    tabList.add(new FloorTabItem(getFriendlyFloorLabel(m), m, false));
                }
            }

            // 5. Mặc định chọn tầng hiện tại nếu chưa chọn hoặc map đã chọn không còn trong danh sách tab
            boolean selectedExists = false;
            if (!TextUtils.isEmpty(mSelectedFloorMap)) {
                for (FloorTabItem t : tabList) {
                    if (RobotMapManager.canonicalize(t.mapName).equals(RobotMapManager.canonicalize(mSelectedFloorMap))
                            || RobotMapManager.normalizeMapName(t.mapName)
                                    .equalsIgnoreCase(RobotMapManager.normalizeMapName(mSelectedFloorMap))
                            || t.mapName.equalsIgnoreCase(mSelectedFloorMap)) {
                        selectedExists = true;
                        break;
                    }
                }
            }
            if (!mHasUserSelectedFloorTab || TextUtils.isEmpty(mSelectedFloorMap) || !selectedExists) {
                mSelectedFloorMap = mCurrentMap;
                mSelectedFloorLabel = (currentFloorCfg != null) ? currentFloorCfg.floorLabel
                        : getFriendlyFloorLabel(mCurrentMap);
            }

            // 6. Tạo các nút bấm tab trên giao diện
            for (final FloorTabItem tab : tabList) {
                final boolean isSelected;
                if (!TextUtils.isEmpty(mSelectedFloorMap)) {
                    isSelected = RobotMapManager.canonicalize(tab.mapName)
                            .equals(RobotMapManager.canonicalize(mSelectedFloorMap)) ||
                            RobotMapManager.normalizeMapName(tab.mapName)
                                    .equalsIgnoreCase(RobotMapManager.normalizeMapName(mSelectedFloorMap))
                            ||
                            tab.mapName.equalsIgnoreCase(mSelectedFloorMap);
                } else {
                    isSelected = tab.isCurrent;
                }

                TextView btn = new TextView(getContext());
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        dpToPx(34));
                lp.setMargins(0, 0, dpToPx(8), 0);
                btn.setLayoutParams(lp);
                btn.setPadding(dpToPx(14), 0, dpToPx(14), 0);
                btn.setGravity(Gravity.CENTER);
                btn.setText(tab.label);
                btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                btn.setSingleLine(true);
                btn.setClickable(true);
                btn.setFocusable(true);

                if (isSelected) {
                    btn.setBackgroundResource(R.drawable.bg_floor_tab_active);
                    btn.setTextColor(0xFFFFFFFF);
                    btn.setTypeface(null, Typeface.BOLD);
                } else {
                    btn.setBackgroundResource(R.drawable.bg_floor_tab_inactive);
                    btn.setTextColor(0xFFBAE6FD);
                    btn.setTypeface(null, Typeface.NORMAL);
                }

                btn.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        mHasUserSelectedFloorTab = true;
                        mSelectedFloorMap = tab.mapName;
                        mSelectedFloorLabel = tab.label.replace(" (Hiện tại)", "").trim();
                        refreshFloorTabsUi();
                        loadStationsFromMap();
                    }
                });

                mContainerFloorTabs.addView(btn);
            }
        } catch (Throwable t) {
            Log.e(TAG, "refreshFloorTabsUi error: " + t.getMessage(), t);
        }
    }

    private void loadStationsFromMap() {
        mStationsList.clear();
        try {
            // Luôn đồng bộ tên bản đồ đang hoạt động từ RobotMapManager / GlobalData
            String activeMap = RobotMapManager.getCurrentMapName();
            if (!TextUtils.isEmpty(activeMap)) {
                mCurrentMap = activeMap;
            }
            String displayMap = !TextUtils.isEmpty(mSelectedFloorMap) ? mSelectedFloorMap : mCurrentMap;
            Log.i(TAG, "Loading stations for display map: " + displayMap + " (robot active: " + mCurrentMap + ")");
            JsonObject mapData = RobotMapManager.buildMapDataJson(displayMap);
            if (mapData != null && mapData.has("places")) {
                JsonArray places = mapData.getAsJsonArray("places");
                for (JsonElement el : places) {
                    JsonObject p = el.getAsJsonObject();
                    if (p.has("name")) {
                        String name = p.get("name").getAsString();
                        // CHỈ THÊM ĐIỂM BÀN VÀ ĐIỂM CHỜ, LOẠI BỎ ĐIỂM SẠC & CHỌN MÓN
                        if (isDeliveryDestination(name) && !mStationsList.contains(name)) {
                            mStationsList.add(name);
                        }
                    }
                }
            }

            // Nếu displayMap đang là bản đồ SLAM đang chạy trên robot, gộp thêm các điểm
            // live từ RobotApi
            boolean isActiveSlam = !TextUtils.isEmpty(mCurrentMap) && !TextUtils.isEmpty(displayMap)
                    && (RobotMapManager.canonicalize(mCurrentMap).equals(RobotMapManager.canonicalize(displayMap)) ||
                            RobotMapManager.normalizeMapName(mCurrentMap)
                                    .equalsIgnoreCase(RobotMapManager.normalizeMapName(displayMap)));
            if (isActiveSlam && RobotApi.getInstance().isApiConnectedService()) {
                try {
                    List<Pose> livePlaces = RobotApi.getInstance().getPlaceList();
                    if (livePlaces != null) {
                        for (Pose lp : livePlaces) {
                            if (lp != null && !TextUtils.isEmpty(lp.getName())) {
                                String n = lp.getName();
                                if (isDeliveryDestination(n) && !mStationsList.contains(n)) {
                                    mStationsList.add(n);
                                }
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "Error loading places: " + t.getMessage());
        }

        // Tự động sắp xếp các điểm ưu tiên nếu tồn tại trong bản đồ hiện tại
        prioritizeStation("tivi");
        prioritizeStation("phòng họp");
        prioritizeStation("cafe");
        prioritizeStation("Stand-by Point");

        rebuildStationButtons();
    }

    private void prioritizeStation(String name) {
        for (int i = 0; i < mStationsList.size(); i++) {
            if (mStationsList.get(i).equalsIgnoreCase(name)) {
                String item = mStationsList.remove(i);
                mStationsList.add(0, item);
                break;
            }
        }
    }

    private void rebuildStationButtons() {
        if (mContainerStationButtons == null || getContext() == null)
            return;
        mContainerStationButtons.removeAllViews();

        if (mStationsList.isEmpty()) {
            TextView emptyTv = new TextView(getContext());
            emptyTv.setText(
                    mIsEnglish ? "No delivery stations found on this map." : "Bản đồ hiện tại chưa có điểm bàn nào.");
            emptyTv.setTextColor(0xFF94A3B8);
            emptyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            emptyTv.setGravity(Gravity.CENTER);
            emptyTv.setPadding(0, dpToPx(30), 0, dpToPx(30));
            mContainerStationButtons.addView(emptyTv);
            return;
        }

        int cols = 4;
        LinearLayout row = null;

        for (int i = 0; i < mStationsList.size(); i++) {
            final String stationName = mStationsList.get(i);

            if (i % cols == 0) {
                row = new LinearLayout(getContext());
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setBaselineAligned(false);
                row.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                rowLp.bottomMargin = dpToPx(8);
                row.setLayoutParams(rowLp);
                mContainerStationButtons.addView(row);
            }

            TextView btn = new TextView(getContext());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dpToPx(50), 1.0f);
            lp.setMargins(dpToPx(4), 0, dpToPx(4), 0);
            lp.gravity = Gravity.CENTER_VERTICAL;
            btn.setLayoutParams(lp);

            btn.setBackgroundResource(R.drawable.bg_station_glass_button);
            btn.setTextColor(0xFFFFFFFF);
            btn.setGravity(Gravity.CENTER);
            btn.setClickable(true);
            btn.setFocusable(true);
            btn.setIncludeFontPadding(false);
            btn.setPadding(dpToPx(4), dpToPx(2), dpToPx(4), dpToPx(2));
            btn.setMaxLines(2);
            btn.setEllipsize(TextUtils.TruncateAt.END);
            btn.setLineSpacing(0, 0.92f);

            // Cân chỉnh cỡ chữ theo độ dài để tên điểm đến hiển thị rõ ràng, không bị tràn
            // hay cắt chữ
            if (stationName.length() > 14) {
                btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
            } else if (stationName.length() > 8) {
                btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            } else {
                btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            }
            btn.setText(stationName);

            try {
                androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                        btn, 8, 12, 1, TypedValue.COMPLEX_UNIT_SP);
            } catch (Throwable ignored) {
            }

            // Click destination -> Assign to current active tray!
            btn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    assignStationToActiveTray(stationName);
                }
            });

            if (row != null) {
                row.addView(btn);
            }
        }

        // Bổ sung các ô placeholder vô hình để hàng cuối luôn có kích thước đều tăm tắp
        // với các hàng trên
        if (row != null && mStationsList.size() % cols != 0) {
            int remainder = cols - (mStationsList.size() % cols);
            for (int k = 0; k < remainder; k++) {
                View placeholder = new View(getContext());
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, dpToPx(50), 1.0f);
                plp.setMargins(dpToPx(4), 0, dpToPx(4), 0);
                plp.gravity = Gravity.CENTER_VERTICAL;
                placeholder.setLayoutParams(plp);
                placeholder.setVisibility(View.INVISIBLE);
                row.addView(placeholder);
            }
        }
    }

    private void assignStationToActiveTray(String stationName) {
        int idx = mActiveTray - 1;
        mTraySlots[idx].destination = stationName;
        mTraySlots[idx].targetMap = !TextUtils.isEmpty(mSelectedFloorMap) ? mSelectedFloorMap : mCurrentMap;
        mTraySlots[idx].targetFloorLabel = !TextUtils.isEmpty(mSelectedFloorLabel) ? mSelectedFloorLabel
                : getFriendlyFloorLabel(mTraySlots[idx].targetMap);

        // Voice pronunciation feedback
        TTSPlayer.playVietnameseText(stationName, null);

        // Auto-advance to next empty tray
        if (mActiveTray == 1) {
            mActiveTray = !mTraySlots[1].hasDestination() ? 2 : (!mTraySlots[2].hasDestination() ? 3 : 1);
        } else if (mActiveTray == 2) {
            mActiveTray = !mTraySlots[2].hasDestination() ? 3 : (!mTraySlots[0].hasDestination() ? 1 : 2);
        } else {
            mActiveTray = !mTraySlots[0].hasDestination() ? 1 : (!mTraySlots[1].hasDestination() ? 2 : 3);
        }

        refreshTrayShelvesUi();
    }

    // Drawer Management
    private void openLeftDrawer() {
        if (mPanelLeftDrawer != null) {
            mPanelLeftDrawer.bringToFront();
            mPanelLeftDrawer.setVisibility(View.VISIBLE);
        }
        if (mDrawerTimer != null)
            mDrawerTimer.cancel();
        mDrawerTimer = new CountDownTimer(30000, 1000) {
            @Override
            public void onTick(long millisUntilFinished) {
                mBtnDrawerClose.setText("✕ " + (millisUntilFinished / 1000));
            }

            @Override
            public void onFinish() {
                closeLeftDrawer();
            }
        }.start();
    }

    private void closeLeftDrawer() {
        if (mDrawerTimer != null) {
            mDrawerTimer.cancel();
            mDrawerTimer = null;
        }
        mPanelLeftDrawer.setVisibility(View.GONE);
    }

    private void showPowerDialog() {
        new AlertDialog.Builder(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("⏻ Tùy chọn nguồn")
                .setMessage("Bạn muốn đưa robot vào trạng thái nào?")
                .setPositiveButton("Khởi động lại", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        TTSPlayer.playVietnameseText("Khởi động lại ứng dụng robot", null);
                        if (getActivity() != null)
                            getActivity().recreate();
                    }
                })
                .setNegativeButton("Chế độ chờ", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        TTSPlayer.playVietnameseText("Robot chuyển sang chế độ chờ", null);
                        closeLeftDrawer();
                    }
                })
                .setNeutralButton("Hủy", null)
                .show();
    }

    private void toggleMusicSelection() {
        final String[] musics = new String[] { "Không có", "Nhạc du dương nhẹ nhàng", "Giai điệu vui tươi",
                "Chuông phục vụ" };
        new AlertDialog.Builder(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Chọn nhạc giao hàng:")
                .setItems(musics, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        mTvMusicTitle.setText(musics[which]);
                        TTSPlayer.playVietnameseText("Đã chọn " + musics[which], null);
                    }
                })
                .setNegativeButton("Hủy", null)
                .show();
    }

    // Settings Dialogs
    private void showSpeedFastDialog() {
        final String[] opts = new String[] { "0.5 m/s", "0.7 m/s (Tiêu chuẩn)", "0.9 m/s (Nhanh)", "1.1 m/s (Tối đa)" };
        final float[] vals = new float[] { 0.5f, 0.7f, 0.9f, 1.1f };
        new AlertDialog.Builder(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Cài đặt tốc độ giao hàng nhanh:")
                .setItems(opts, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        mSpeedFast = vals[which];
                        mTvValSpeedFast.setText(opts[which] + " ›");
                        Toast.makeText(getContext(), "Đã lưu tốc độ nhanh: " + opts[which], Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void showSpeedWaterDialog() {
        final String[] opts = new String[] { "0.3 m/s (Cực êm)", "0.4 m/s", "0.5 m/s (Tiêu chuẩn)", "0.6 m/s" };
        final float[] vals = new float[] { 0.3f, 0.4f, 0.5f, 0.6f };
        new AlertDialog.Builder(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Cài đặt tốc độ giao các món nước:")
                .setItems(opts, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        mSpeedWater = vals[which];
                        mTvValSpeedWater.setText(opts[which] + " ›");
                        Toast.makeText(getContext(), "Đã lưu tốc độ món nước: " + opts[which], Toast.LENGTH_SHORT)
                                .show();
                    }
                })
                .show();
    }

    private void showSpeedReturnDialog() {
        final String[] opts = new String[] { "0.5 m/s", "0.6 m/s (Tiêu chuẩn)", "0.8 m/s" };
        final float[] vals = new float[] { 0.5f, 0.6f, 0.8f };
        new AlertDialog.Builder(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Tốc độ trở về vị trí ban đầu:")
                .setItems(opts, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        mSpeedReturn = vals[which];
                        mTvValSpeedReturn.setText(opts[which] + " ›");
                        Toast.makeText(getContext(), "Đã lưu tốc độ trở về: " + opts[which], Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void showTableWaitTimeDialog() {
        final String[] opts = new String[] { "15 giây", "20 giây", "30 giây (Tiêu chuẩn)", "45 giây", "60 giây" };
        final int[] vals = new int[] { 15, 20, 30, 45, 60 };
        new AlertDialog.Builder(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Thời gian chờ tại bàn:")
                .setItems(opts, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        mTableWaitTimeSec = vals[which];
                        mTvValTableWaitTime.setText(opts[which] + " ›");
                    }
                })
                .show();
    }

    private void showStationsListDialog() {
        CharSequence[] items = new CharSequence[mStationsList.size()];
        for (int i = 0; i < mStationsList.size(); i++) {
            items[i] = "📍 " + mStationsList.get(i);
        }
        new AlertDialog.Builder(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Danh mục điểm đến (" + mStationsList.size() + " điểm):")
                .setItems(items, null)
                .setPositiveButton("Xong", null)
                .show();
    }

    private void showFloorSwitchDialog() {
        final List<String> maps = RobotMapManager.getAvailableMapList();
        if (maps.isEmpty()) {
            maps.add("tăng 2-1110154527");
            maps.add("MT1map-0721090621");
        }

        CharSequence[] items = new CharSequence[maps.size()];
        for (int i = 0; i < maps.size(); i++) {
            String m = maps.get(i);
            String label = getFriendlyFloorLabel(m);
            items[i] = "🏢 " + label + " (" + m + ")";
        }

        new AlertDialog.Builder(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("Chọn tầng hoạt động:")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        final String chosen = maps.get(which);
                        Toast.makeText(getContext(), "Đang đổi sang " + getFriendlyFloorLabel(chosen) + "...",
                                Toast.LENGTH_SHORT).show();
                        RobotMapManager.switchMap(chosen, new CommandListener() {
                            @Override
                            public void onResult(int result, String message) {
                                if (getActivity() != null) {
                                    getActivity().runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            mCurrentMap = chosen;
                                            if (GlobalData.getInstance() != null) {
                                                GlobalData.getInstance().setCurrentMapName(chosen);
                                            }
                                            loadStationsFromMap();
                                            TTSPlayer.playVietnameseText(
                                                    "Đã chuyển sang " + getFriendlyFloorLabel(chosen), null);
                                        }
                                    });
                                }
                            }
                        });
                    }
                })
                .setNegativeButton("Đóng", null)
                .show();
    }

    // ==========================================
    // CÁCH 1 & CÁCH 2: RELOCALIZATION & POSE RESTORE
    // ==========================================

    private void performAutoPoseRestore() {
        if (RobotPosePersistenceManager.getInstance() == null
                || !RobotPosePersistenceManager.getInstance().hasSavedPose()) {
            return;
        }
        RobotPosePersistenceManager.getInstance()
                .checkAndAutoRestorePose(new RobotPosePersistenceManager.RelocalizeCallback() {
                    @Override
                    public void onResult(final boolean success, final String message) {
                        mHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (success) {
                                    updateLocalizationBadge(true);
                                    Toast.makeText(getContext(), "✅ Đã tự động khôi phục vị trí robot!",
                                            Toast.LENGTH_SHORT).show();
                                    TTSPlayer.playVietnameseText("Đã tự động khôi phục vị trí robot", null);
                                } else {
                                    Log.w(TAG, "Không thể tự động khôi phục: " + message);
                                }
                            }
                        });
                    }
                });
    }

    private void startLocalizationMonitor() {
        if (mLocalizationCheckerRunnable != null) {
            mHandler.removeCallbacks(mLocalizationCheckerRunnable);
        }
        mLocalizationCheckerRunnable = new Runnable() {
            @Override
            public void run() {
                try {
                    updateClock();
                    updateBatteryStatus();
                    if (RobotApi.getInstance().isApiConnectedService()) {
                        RobotApi.getInstance().isRobotEstimate(0, new CommandListener() {
                            @Override
                            public void onResult(int res, final String msg) {
                                final boolean localized = "true".equalsIgnoreCase(msg);
                                mHandler.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        updateLocalizationBadge(localized);
                                    }
                                });
                            }
                        });
                    }
                } catch (Throwable ignored) {
                }
                mHandler.postDelayed(this, 4000);
            }
        };
        mHandler.post(mLocalizationCheckerRunnable);
    }

    private void updateLocalizationBadge(boolean localized) {
        mIsEstimateValid = localized;
        if (mTvLocalizationStatus != null) {
            if (localized) {
                mTvLocalizationStatus.setVisibility(View.GONE);
            } else {
                mTvLocalizationStatus.setVisibility(View.VISIBLE);
                mTvLocalizationStatus.setText("⚠️ MẤT VỊ TRÍ");
            }
        }
    }

    /**
     * Cách 2: Hộp thoại 1-chạm định vị tại Trạm Sạc / Điểm Chờ / Khôi phục vị trí
     * đã lưu
     */
    private void showQuickRelocalizeDialog() {
        if (getContext() == null)
            return;
        List<String> options = new ArrayList<>();
        options.add("⚡ 1-Chạm: Định vị tại Trạm Sạc");
        options.add("🏠 1-Chạm: Định vị tại Điểm Chờ ");
        options.add("🛗 1-Chạm: Định vị trong Cabin (TrongThangMay)");
        if (RobotPosePersistenceManager.getInstance() != null
                && RobotPosePersistenceManager.getInstance().hasSavedPose()) {
            options.add("💾 Khôi phục vị trí lưu gần nhất ("
                    + RobotPosePersistenceManager.getInstance().getLastPlaceName() + ")");
        }
        options.add("📍 Chọn điểm trên bản đồ...");
        options.add("🔄 Tự động quét");

        final CharSequence[] items = options.toArray(new CharSequence[0]);
        new AlertDialog.Builder(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("📍 LẤY LẠI VỊ TRÍ ROBOT")
                .setItems(items, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String chosen = items[which].toString();
                        if (chosen.contains("Trạm Sạc")) {
                            relocalizeToChargingDock();
                        } else if (chosen.contains("Điểm Chờ")) {
                            relocalizeToStandbyPoint();
                        } else if (chosen.contains("Cabin") || chosen.contains("TrongThangMay")) {
                            relocalizeToElevatorCabin();
                        } else if (chosen.contains("Khôi phục vị trí lưu")) {
                            relocalizeToLastSavedPose();
                        } else if (chosen.contains("Chọn điểm bất kỳ")) {
                            showRelocalizePickStationDialog();
                        } else if (chosen.contains("360°")) {
                            performAuto360ScanRelocalize();
                        }
                    }
                })
                .setNegativeButton("Đóng", null)
                .show();
    }

    private void relocalizeToElevatorCabin() {
        JsonObject place = RobotMapManager.getPlaceByName(mCurrentMap, "TrongThangMay");
        if (place == null)
            place = RobotMapManager.getPlaceByName(mCurrentMap, "TrongThangMay_T1");
        if (place == null)
            place = RobotMapManager.getPlaceByName(mCurrentMap, "TrongThangMay_T2");

        if (place != null) {
            float x = place.get("x").getAsFloat();
            float y = place.get("y").getAsFloat();
            float theta = place.has("theta") ? place.get("theta").getAsFloat() : 0.0f;
            relocalizeRobotTo(x, y, theta, "TrongThangMay");
        } else {
            Toast.makeText(getContext(), "Chưa có điểm 'TrongThangMay' trên bản đồ này!", Toast.LENGTH_SHORT).show();
            TTSPlayer.playVietnameseText("Chưa có điểm trong thang máy", null);
        }
    }

    private void relocalizeToChargingDock() {
        JsonObject place = RobotMapManager.getPlaceByName(mCurrentMap, "Charging Point");
        if (place == null)
            place = RobotMapManager.getPlaceByName(mCurrentMap, "Charging");
        float x = 0.6f;
        float y = -0.31f;
        float theta = 0.0f;
        String exactName = "Charging Point";
        if (place != null) {
            x = (float) place.get("x").getAsDouble();
            y = (float) place.get("y").getAsDouble();
            theta = (float) place.get("theta").getAsDouble();
            if (place.has("name"))
                exactName = place.get("name").getAsString();
        }
        relocalizeRobotTo(x, y, theta, exactName);
    }

    private void relocalizeToStandbyPoint() {
        JsonObject place = RobotMapManager.getPlaceByName(mCurrentMap, "Stand-by Point");
        if (place == null)
            place = RobotMapManager.getPlaceByName(mCurrentMap, "Stand-by");
        float x = 2.0f;
        float y = 6.01f;
        float theta = 0.0f;
        String exactName = "Stand-by Point";
        if (place != null) {
            x = (float) place.get("x").getAsDouble();
            y = (float) place.get("y").getAsDouble();
            theta = (float) place.get("theta").getAsDouble();
            if (place.has("name"))
                exactName = place.get("name").getAsString();
        }
        relocalizeRobotTo(x, y, theta, exactName);
    }

    private void relocalizeToLastSavedPose() {
        if (RobotPosePersistenceManager.getInstance() == null
                || !RobotPosePersistenceManager.getInstance().hasSavedPose()) {
            Toast.makeText(getContext(), "Chưa có vị trí lưu trước đó", Toast.LENGTH_SHORT).show();
            return;
        }
        float x = RobotPosePersistenceManager.getInstance().getLastX();
        float y = RobotPosePersistenceManager.getInstance().getLastY();
        float theta = RobotPosePersistenceManager.getInstance().getLastTheta();
        String place = RobotPosePersistenceManager.getInstance().getLastPlaceName();
        relocalizeRobotTo(x, y, theta, "Vị trí đã lưu (" + place + ")");
    }

    private void showRelocalizePickStationDialog() {
        try {
            JsonObject mapData = RobotMapManager.buildMapDataJson(mCurrentMap);
            if (mapData != null && mapData.has("places")) {
                com.google.gson.JsonArray places = mapData.getAsJsonArray("places");
                final List<JsonObject> placeObjects = new ArrayList<>();
                List<String> names = new ArrayList<>();
                for (com.google.gson.JsonElement el : places) {
                    JsonObject p = el.getAsJsonObject();
                    placeObjects.add(p);
                    String name = p.get("name").getAsString();
                    double px = p.get("x").getAsDouble();
                    double py = p.get("y").getAsDouble();
                    names.add("📍 " + name + " (X=" + px + ", Y=" + py + ")");
                }

                final CharSequence[] items = names.toArray(new CharSequence[0]);
                new AlertDialog.Builder(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                        .setTitle("Chọn điểm đặt vị trí:")
                        .setItems(items, new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                JsonObject p = placeObjects.get(which);
                                float x = (float) p.get("x").getAsDouble();
                                float y = (float) p.get("y").getAsDouble();
                                float theta = (float) p.get("theta").getAsDouble();
                                String name = p.get("name").getAsString();
                                relocalizeRobotTo(x, y, theta, name);
                            }
                        })
                        .setNegativeButton("Hủy", null)
                        .show();
                return;
            }
        } catch (Throwable ignored) {
        }
        Toast.makeText(getContext(), "Không tìm thấy danh sách điểm trên bản đồ", Toast.LENGTH_SHORT).show();
    }

    private boolean mIsScanning360 = false;
    private AlertDialog mScan360ProgressDialog = null;

    private void performAuto360ScanRelocalize() {
        if (mIsScanning360)
            return;
        mIsScanning360 = true;

        TTSPlayer.playVietnameseText("Robot bắt đầu xoay 360 độ để quét Laser tìm lại vị trí...", null);

        // 1. Nếu có tọa độ lưu gần nhất, nạp tọa độ mồi trước vào thuật toán
        if (RobotPosePersistenceManager.getInstance() != null
                && RobotPosePersistenceManager.getInstance().hasSavedPose()) {
            float sx = RobotPosePersistenceManager.getInstance().getLastX();
            float sy = RobotPosePersistenceManager.getInstance().getLastY();
            float sth = RobotPosePersistenceManager.getInstance().getLastTheta();
            try {
                org.json.JSONObject params = new org.json.JSONObject();
                params.put(Definition.JSON_NAVI_POSITION_X, sx);
                params.put(Definition.JSON_NAVI_POSITION_Y, sy);
                params.put(Definition.JSON_NAVI_POSITION_THETA, sth);
                RobotApi.getInstance().setPoseEstimate(0, params.toString(), null);
            } catch (Throwable ignored) {
            }
        }

        // 2. Kích hoạt thuật toán resetEstimate (Action ID 24) chính thức của OrionStar
        // với 5 lần thử
        try {
            if (RobotApi.getInstance().isApiConnectedService()) {
                RobotApi.getInstance().resetEstimate(0, 5, new CommandListener() {
                    @Override
                    public void onResult(int res, String msg) {
                        Log.i(TAG, "resetEstimate result: " + res + ", msg=" + msg);
                    }
                });
            }
        } catch (Throwable ignored) {
        }

        // 3. Ra lệnh cho khung gầm robot quay nhẹ nhàng tại chỗ (20 độ/giây) để Laser
        // quét các vách tường
        try {
            if (RobotApi.getInstance().isApiConnectedService()) {
                RobotApi.getInstance().turnLeft(0, 20.0f, new CommandListener() {
                    @Override
                    public void onResult(int res, String msg) {
                        Log.i(TAG, "turnLeft result: " + res + ", msg=" + msg);
                    }
                });
            }
        } catch (Throwable ignored) {
        }

        // 4. Hiển thị Dialog thông báo tiến trình quét
        if (getContext() != null) {
            AlertDialog.Builder builder = new AlertDialog.Builder(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK);
            builder.setTitle("🔄 Đang quét Laser 360° tìm vị trí");
            builder.setMessage(
                    "Robot đang từ từ xoay quanh để đối chiếu Laser với bản đồ...\n\nQuá trình này mất khoảng 10 - 18 giây.");
            builder.setCancelable(false);
            builder.setNegativeButton("Dừng quét", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    stop360ScanRelocalize(false);
                }
            });
            mScan360ProgressDialog = builder.show();
        }

        // 5. Vòng lặp kiểm tra định vị mỗi 1.2 giây trong tối đa 20 giây
        final long startTime = System.currentTimeMillis();
        final Runnable checkScanRunnable = new Runnable() {
            @Override
            public void run() {
                if (!mIsScanning360)
                    return;

                long elapsed = System.currentTimeMillis() - startTime;
                if (RobotApi.getInstance().isApiConnectedService()) {
                    RobotApi.getInstance().isRobotEstimate(0, new CommandListener() {
                        @Override
                        public void onResult(int res, String msg) {
                            if ("true".equalsIgnoreCase(msg)) {
                                // ĐÃ TÌM THẤY VỊ TRÍ!
                                mHandler.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        stop360ScanRelocalize(true);
                                    }
                                });
                                return;
                            }
                        }
                    });
                }

                if (elapsed > 20000) {
                    // Hết thời gian xoay 360 độ (1 vòng hoàn chỉnh) mà chưa nhận diện được
                    stop360ScanRelocalize(false);
                } else {
                    mHandler.postDelayed(this, 1200);
                }
            }
        };
        mHandler.postDelayed(checkScanRunnable, 2000);
    }

    private void stop360ScanRelocalize(boolean success) {
        mIsScanning360 = false;
        try {
            if (RobotApi.getInstance().isApiConnectedService()) {
                RobotApi.getInstance().stopMove(0, null);
            }
        } catch (Throwable ignored) {
        }

        if (mScan360ProgressDialog != null && mScan360ProgressDialog.isShowing()) {
            mScan360ProgressDialog.dismiss();
            mScan360ProgressDialog = null;
        }

        if (success) {
            updateLocalizationBadge(true);
            if (RobotPosePersistenceManager.getInstance() != null) {
                RobotPosePersistenceManager.getInstance().pollAndSaveCurrentPose("Quét 360° thành công");
            }
            Toast.makeText(getContext(), "✅ Đã tìm thấy vị trí Robot thành công!", Toast.LENGTH_LONG).show();
            TTSPlayer.playVietnameseText("Đã tìm thấy vị trí robot thành công!", null);
        } else {
            Toast.makeText(getContext(),
                    "⚠️ Không thể nhận diện vị trí tự động. Hãy dùng nút 'Định vị tại Trạm Sạc / Điểm Chờ'.",
                    Toast.LENGTH_LONG).show();
            TTSPlayer.playVietnameseText("Không thể xác định vị trí. Vui lòng bấm định vị tại Trạm Sạc hoặc Điểm Chờ.",
                    null);
            showQuickRelocalizeDialog();
        }
    }

    private void relocalizeRobotTo(final float x, final float y, final float theta, final String label) {
        TTSPlayer.playVietnameseText("Đang định vị tại " + label, null);
        Toast.makeText(getContext(), "📍 Đang thiết lập vị trí: " + label + "...", Toast.LENGTH_SHORT).show();

        if (RobotPosePersistenceManager.getInstance() != null) {
            RobotPosePersistenceManager.getInstance().applyPoseEstimate(x, y, theta, label,
                    new RobotPosePersistenceManager.RelocalizeCallback() {
                        @Override
                        public void onResult(final boolean success, final String message) {
                            mHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (success) {
                                        updateLocalizationBadge(true);
                                        Toast.makeText(getContext(), "✅ Định vị thành công tại " + label + "!",
                                                Toast.LENGTH_LONG).show();
                                        TTSPlayer.playVietnameseText("Định vị thành công", null);
                                    } else {
                                        Toast.makeText(getContext(), "⚠️ Không thể định vị: " + message,
                                                Toast.LENGTH_SHORT).show();
                                    }
                                }
                            });
                        }
                    });
        }
    }

    // Delivery Process
    private void startDelivery(float speed, String modeName) {
        mIsReturningHome = false;
        mCurrentSpeed = (speed > 0.1f) ? speed : 0.6f;
        mActiveDeliveryQueue.clear();

        for (TraySlot slot : mTraySlots) {
            if (slot.hasDestination()) {
                mActiveDeliveryQueue.add(slot);
            }
        }

        if (mActiveDeliveryQueue.isEmpty()) {
            Toast.makeText(getContext(), "⚠️ Vui lòng chọn điểm đến cho ít nhất 1 tầng!", Toast.LENGTH_SHORT).show();
            if (mIsEnglish) {
                TTSPlayer.playEnglishText("Please select destination for at least one tray.", null);
            } else {
                TTSPlayer.playVietnameseText("Vui lòng chọn điểm đến cần giao món.", null);
            }
            return;
        }

        // Kiểm tra xem có khay nào cần giao liên tầng (khác bản đồ hiện tại) không
        TraySlot crossFloorSlot = null;
        for (TraySlot slot : mActiveDeliveryQueue) {
            if (!TextUtils.isEmpty(slot.targetMap) && !isSameMap(slot.targetMap, mCurrentMap)) {
                crossFloorSlot = slot;
                break;
            }
        }

        if (crossFloorSlot != null) {
            Log.i(TAG, "Cross-floor destination detected: " + crossFloorSlot.destination + " on "
                    + crossFloorSlot.targetMap);
            confirmAndLaunchMultiFloorMission(mCurrentMap, crossFloorSlot.targetMap, crossFloorSlot.destination);
            return;
        }

        mIsDelivering = true;
        mCurrentQueueIndex = 0;

        // Show delivering overlay
        mPanelDeliveryConfig.setVisibility(View.GONE);
        mOverlayDelivering.setVisibility(View.VISIBLE);
        startDeliveryAdSlideshow(mIvDeliveryAdBanner);

        String speedMsg = modeName + " (" + String.format(Locale.US, "%.1f", mCurrentSpeed) + " m/s)";
        Toast.makeText(getContext(), speedMsg, Toast.LENGTH_SHORT).show();

        if (mIsEnglish) {
            TTSPlayer.playEnglishText("Robot is starting delivery, please watch out!", null);
        } else {
            TTSPlayer.playVietnameseText("Robot bắt đầu đi giao hàng, quý khách chú ý!", null);
        }
        broadcastStatusToPc("DELIVERY_STARTED");

        executeNextDeliveryLeg();
    }

    private void executeNextDeliveryLeg() {
        if (!mIsDelivering)
            return;

        if (mCurrentQueueIndex >= mActiveDeliveryQueue.size()) {
            onAllDeliveriesCompleted();
            return;
        }

        TraySlot current = mActiveDeliveryQueue.get(mCurrentQueueIndex);

        // Eyes traveling
        mTvRobotEyeLeft.setText("●  ●");
        mTvRobotEyeRight.setText("●  ●");

        mTvDeliveryTitle.setText(mIsEnglish ? ("ROBOT DELIVERING (Tray " + current.number + "/3)")
                : ("ROBOT ĐANG GIAO HÀNG (Tầng " + current.number + "/3)"));
        mTvDeliveryCurrentTarget
                .setText((mIsEnglish ? "GOING TO: " : "ĐANG TỚI: ") + current.destination.toUpperCase());
        mTvDeliveryTrayInfo.setText(mIsEnglish ? ("Delivering items on Tray " + current.number)
                : ("Giao thức ăn tại Tầng " + current.number));

        mTvDeliveryArrivalPrompt.setVisibility(View.GONE);
        mBtnConfirmTaken.setVisibility(View.GONE);

        // SLAM navigate
        navigateRobotTo(current.destination);
    }

    private void onArrivedAtDestination() {
        mHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!mIsDelivering || mCurrentQueueIndex >= mActiveDeliveryQueue.size()) {
                    scheduleStandbyIdleTimer();
                    return;
                }

                TraySlot current = mActiveDeliveryQueue.get(mCurrentQueueIndex);

                // Happy eyes
                mTvRobotEyeLeft.setText("^  ^");
                mTvRobotEyeRight.setText("^  ^");

                mTvDeliveryTitle.setText(mIsEnglish ? "🎉 ARRIVED!" : "🎉 ĐÃ TỚI NƠI!");
                mTvDeliveryCurrentTarget.setText(current.destination.toUpperCase());
                mTvDeliveryArrivalPrompt.setText(mIsEnglish ? ("Please receive items on Tray " + current.number + "!")
                        : ("Kính mời quý khách nhận món tại Tầng " + current.number + "!"));
                mTvDeliveryArrivalPrompt.setVisibility(View.VISIBLE);
                mBtnConfirmTaken.setVisibility(View.VISIBLE);

                if (mIsEnglish) {
                    TTSPlayer.playEnglishText(
                            "Welcome! Your items have arrived on Tray " + current.number + ". Please take your items!",
                            null);
                } else {
                    TTSPlayer.playVietnameseText("Kính chào quý khách! Món ăn đã tới tại Tầng " + current.number
                            + ", xin kính mời quý khách nhận món!", null);
                }

                startCountdownTimer();
            }
        });
    }

    private void startCountdownTimer() {
        if (mArrivalTimer != null)
            mArrivalTimer.cancel();
        mArrivalTimer = new CountDownTimer(mTableWaitTimeSec * 1000L, 1000) {
            @Override
            public void onTick(long millisUntilFinished) {
                int s = (int) (millisUntilFinished / 1000);
                mBtnConfirmTaken.setText(
                        mIsEnglish ? ("✅ FINISHED TAKING (" + s + "s)") : ("✅ ĐÃ LẤY MÓN - TIẾP TỤC (" + s + "s)"));
            }

            @Override
            public void onFinish() {
                onCustomerTakenFood();
            }
        }.start();
    }

    private void onCustomerTakenFood() {
        if (mArrivalTimer != null) {
            mArrivalTimer.cancel();
            mArrivalTimer = null;
        }

        if (mIsEnglish) {
            TTSPlayer.playEnglishText("Thank you, enjoy your meal!", null);
        } else {
            TTSPlayer.playVietnameseText("Cảm ơn quý khách, chúc quý khách ngon miệng!", null);
        }

        mCurrentQueueIndex++;
        mHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                executeNextDeliveryLeg();
            }
        }, 2000);
    }

    private String findStandbyStation() {
        // 1. Search in mStationsList for Stand-by or Điểm chờ
        for (String s : mStationsList) {
            String lower = s.toLowerCase(Locale.ROOT).trim();
            if (lower.equals("stand-by point") || lower.equals("standby point") || lower.equals("standby")
                    || lower.equals("điểm chờ") || lower.equals("diem cho")) {
                return s;
            }
        }
        for (String s : mStationsList) {
            String lower = s.toLowerCase(Locale.ROOT).trim();
            if (lower.contains("stand") || lower.contains("chờ") || lower.contains("cho")) {
                return s;
            }
        }
        // 2. Search for charging stations as fallback
        for (String s : mStationsList) {
            String lower = s.toLowerCase(Locale.ROOT).trim();
            if (lower.contains("charg") || lower.contains("sạc") || lower.contains("sac")) {
                return s;
            }
        }
        // 3. Search in all map places
        try {
            JsonObject mapData = RobotMapManager.buildMapDataJson(mCurrentMap);
            if (mapData != null && mapData.has("places")) {
                JsonArray places = mapData.getAsJsonArray("places");
                for (JsonElement el : places) {
                    String name = el.getAsJsonObject().get("name").getAsString();
                    String lower = name.toLowerCase(Locale.ROOT).trim();
                    if (lower.contains("stand") || lower.contains("chờ") || lower.contains("cho")) {
                        return name;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return "Stand-by Point";
    }

    private void resetAllTrays() {
        mTraySlots[0].destination = "";
        mTraySlots[1].destination = "";
        mTraySlots[2].destination = "";
        mActiveTray = 1;
        mActiveDeliveryQueue.clear();
        mCurrentQueueIndex = 0;
        refreshTrayShelvesUi();
    }

    private static final long STANDBY_IDLE_DELAY_MS = 120000L;
    private final Runnable mStandbyIdleRunnable = new Runnable() {
        @Override
        public void run() {
            triggerAutoStandbyIfIdle();
        }
    };

    private void cancelStandbyIdleTimer() {
        if (mHandler != null) {
            mHandler.removeCallbacks(mStandbyIdleRunnable);
        }
    }

    private void scheduleStandbyIdleTimer() {
        cancelStandbyIdleTimer();
        if (mIsDelivering || mIsCruising || mIsMultiDelivering || mIsReturningHome) return;
        if (mHandler != null) {
            mHandler.postDelayed(mStandbyIdleRunnable, STANDBY_IDLE_DELAY_MS);
        }
    }

    private void triggerAutoStandbyIfIdle() {
        if (mIsDelivering || mIsCruising || mIsMultiDelivering || mIsReturningHome) return;
        try {
            if (RobotApi.getInstance().isApiConnectedService() && RobotApi.getInstance().getChargeStatus()) {
                return;
            }
        } catch (Throwable ignored) {}

        final String standby = findStandbyStation();
        if (TextUtils.isEmpty(standby) || isRobotNearDestination(standby, 0.90)) {
            return;
        }
        if (getContext() != null) {
            Toast.makeText(getContext(), "⏳ Hết nhiệm vụ 120s — tự động về " + standby, Toast.LENGTH_SHORT).show();
        }
        TTSPlayer.playVietnameseText("Đã hết nhiệm vụ, robot tự động quay về " + standby, null);
        mIsReturningHome = true;
        mCurrentSpeed = (mSpeedReturn > 0.1f) ? mSpeedReturn : 0.6f;
        navigateRobotTo(standby);
    }

    private void onReturnedHome() {
        mIsDelivering = false;
        mIsReturningHome = false;

        mTvRobotEyeLeft.setText("^  ^");
        mTvRobotEyeRight.setText("^  ^");

        if (mIsEnglish) {
            TTSPlayer.playEnglishText("Robot has returned to standby station. Ready for next service!", null);
        } else {
            TTSPlayer.playVietnameseText("Robot đã trở về vị trí chờ, sẵn sàng tiếp tục phục vụ!", null);
        }

        Toast.makeText(getContext(), "✅ Robot đã trở về điểm chờ thành công!", Toast.LENGTH_LONG).show();
        broadcastStatusToPc("DELIVERY_COMPLETED");

        resetAllTrays();
        stopDeliveryAdSlideshow();
        mOverlayDelivering.setVisibility(View.GONE);
        mPanelDeliveryConfig.setVisibility(View.VISIBLE);
    }

    private void onAllDeliveriesCompleted() {
        mIsReturningHome = true;
        mTvRobotEyeLeft.setText("★  ★");
        mTvRobotEyeRight.setText("★  ★");
        mTvDeliveryTitle.setText(mIsEnglish ? "TASK COMPLETED!" : "NHIỆM VỤ HOÀN THÀNH!");

        final String homeStation = findStandbyStation();
        mTvDeliveryCurrentTarget.setText((mIsEnglish ? "RETURNING TO: " : "TRỞ VỀ: ") + homeStation.toUpperCase());
        mTvDeliveryTrayInfo.setText(mIsEnglish ? "All trays delivered. Returning to standby."
                : "Đã giao xong tất cả các tầng. Đang về điểm chờ.");
        mTvDeliveryArrivalPrompt.setVisibility(View.GONE);
        mBtnConfirmTaken.setVisibility(View.GONE);

        if (mIsEnglish) {
            TTSPlayer.playEnglishText("Task completed! Robot is returning to " + homeStation + ".", null);
        } else {
            TTSPlayer.playVietnameseText("Nhiệm vụ hoàn thành, robot đang trở về " + homeStation + " phục vụ!", null);
        }
        broadcastStatusToPc("DELIVERY_RETURNING_HOME");

        // Set return speed
        mCurrentSpeed = (mSpeedReturn > 0.1f) ? mSpeedReturn : 0.6f;
        navigateRobotTo(homeStation);
    }

    private void abortDelivery() {
        if (mArrivalTimer != null) {
            mArrivalTimer.cancel();
            mArrivalTimer = null;
        }
        mIsDelivering = false;
        mIsReturningHome = false;

        try {
            if (RobotApi.getInstance().isApiConnectedService()) {
                RobotApi.getInstance().stopNavigation(0);
                RobotApi.getInstance().stopMove(0, null);
            }
        } catch (Throwable ignored) {
        }

        stopDeliveryAdSlideshow();
        mOverlayDelivering.setVisibility(View.GONE);
        mPanelDeliveryConfig.setVisibility(View.VISIBLE);
        refreshTrayShelvesUi();
    }

    private void navigateRobotTo(final String dest) {
        if (TextUtils.isEmpty(dest))
            return;
        Log.i(TAG, "Navigating to: " + dest + ", speed: " + mCurrentSpeed + ", returningHome=" + mIsReturningHome);

        // Kích hoạt đảm bảo radar LiDAR đang hoạt động trước khi điều hướng
        try {
            if (RobotApi.getInstance().isApiConnectedService()) {
                RobotApi.getInstance().updateRadarStatus(0, true, null);
            }
        } catch (Throwable ignored) {
        }

        navigateRobotToInternal(dest);
    }

    private long mNavSeqId = 0L;

    private boolean isRobotNearDestination(String destName, double radiusMeters) {
        if (TextUtils.isEmpty(destName)) return false;
        try {
            if (!RobotApi.getInstance().isApiConnectedService()) return false;
            com.ainirobot.coreservice.client.actionbean.Pose cur = RobotApi.getInstance().getCurrentPose();
            if (cur == null) return false;
            String curMap = RobotMapManager.getCurrentMapName();
            com.google.gson.JsonObject p = RobotMapManager.getPlaceByName(curMap, destName);
            if (p != null && p.has("x") && p.has("y")) {
                double dx = cur.getX() - p.get("x").getAsDouble();
                double dy = cur.getY() - p.get("y").getAsDouble();
                return Math.hypot(dx, dy) <= radiusMeters;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    private void navigateRobotToInternal(final String dest) {
        final long mySeq = ++mNavSeqId;
        try {
            if (RobotApi.getInstance().isApiConnectedService()) {
                try {
                    RobotApi.getInstance().stopNavigation(0);
                    RobotApi.getInstance().stopAutoChargeAction(0, true);
                    RobotApi.getInstance().updateRadarStatus(0, true, null);
                } catch (Throwable ignored) {
                }

                // Apply speed to RobotApi
                try {
                    RobotApi.getInstance().setLineSpeed(0, String.format(Locale.US, "%.1f", mCurrentSpeed), null);
                } catch (Throwable t) {
                    Log.w(TAG, "setLineSpeed error: " + t.getMessage());
                }

                mHandler.postDelayed(() -> {
                    if (mySeq != mNavSeqId) return;
                    try {
                        final ActionListener navListener = new ActionListener() {
                                    @Override
                                    public void onResult(int status, String responseString) throws android.os.RemoteException {
                                        if (mySeq != mNavSeqId) return;
                                        Log.i(TAG, "startNavigation onResult: " + status + ", " + responseString);
                                        if (status == Definition.RESULT_OK || "succeed".equalsIgnoreCase(responseString)) {
                                            mHandler.post(new Runnable() {
                                                @Override
                                                public void run() {
                                                    if (mySeq != mNavSeqId) return;
                                                    if (mIsReturningHome) {
                                                        onReturnedHome();
                                                    } else {
                                                        onArrivedAtDestination();
                                                    }
                                                }
                                            });
                                        }
                                    }

                                    @Override
                                    public void onError(int errorCode, String errorString) throws android.os.RemoteException {
                                        if (mySeq != mNavSeqId) return;
                                        Log.e(TAG, "startNavigation error: " + errorCode + ", " + errorString);
                                        mHandler.post(new Runnable() {
                                            @Override
                                            public void run() {
                                                if (mySeq != mNavSeqId) return;
                                                if (errorCode == Definition.ERROR_IN_DESTINATION || errorCode == -113
                                                        || isRobotNearDestination(dest, 0.95)) {
                                                    Log.i(TAG, "Robot is already near/in destination (" + errorCode + ") to " + dest
                                                            + ", marking arrived successfully!");
                                                    if (mIsReturningHome) {
                                                        onReturnedHome();
                                                    } else {
                                                        onArrivedAtDestination();
                                                    }
                                                    return;
                                                }
                                                String errLow = errorString != null ? errorString.toLowerCase() : "";
                                                if (errLow.contains("cancel") || errLow.contains("stop")) {
                                                    Log.i(TAG, "Ignoring cancelled navigation error: " + errorString);
                                                    return;
                                                }
                                                Toast.makeText(getContext(),
                                                        "Lỗi điều hướng (" + errorCode + "): " + errorString, Toast.LENGTH_LONG)
                                                        .show();
                                                if (mIsEnglish) {
                                                    TTSPlayer.playEnglishText("Navigation error, please check path.", null);
                                                } else {
                                                    TTSPlayer.playVietnameseText(
                                                            "Không thể di chuyển đến " + dest + ", vui lòng kiểm tra vật cản.",
                                                            null);
                                                }
                                            }
                                        });
                                    }

                                    @Override
                                    public void onStatusUpdate(int status, String data) throws android.os.RemoteException {
                                        Log.i(TAG, "onStatusUpdate: " + status + " data=" + data);
                                    }
                                };
                        int ret = RobotApi.getInstance().startNavigation(0, dest, 0.75, (double) mCurrentSpeed, 90 * 1000, navListener);
                        if (ret < 0) {
                            Log.w(TAG, "startNavigation(" + dest + ") rejected immediately (ret=" + ret + "), retrying in 800ms...");
                            try {
                                RobotApi.getInstance().stopAutoChargeAction(0, true);
                                RobotApi.getInstance().stopChargingByApp();
                                RobotApi.getInstance().updateRadarStatus(0, true, null);
                            } catch (Throwable ignored) {}
                            mHandler.postDelayed(() -> {
                                if (mySeq != mNavSeqId) return;
                                try {
                                    RobotApi.getInstance().startNavigation(0, dest, 0.75, (double) mCurrentSpeed, 90 * 1000, navListener);
                                } catch (Throwable ignored) {}
                            }, 800);
                        }
                    } catch (Throwable t) {
                        Log.e(TAG, "delayed startNavigation error: " + t.getMessage());
                    }
                }, 150);
            } else {
                // Testing simulation when CoreService is not available
                mHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (mIsReturningHome) {
                            onReturnedHome();
                        } else {
                            onArrivedAtDestination();
                        }
                    }
                }, 4000);
            }
        } catch (Throwable t) {
            Log.e(TAG, "navigate error: " + t.getMessage());
            mHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (mIsReturningHome) {
                        onReturnedHome();
                    } else {
                        onArrivedAtDestination();
                    }
                }
            }, 4000);
        }
    }

    private void broadcastStatusToPc(String event) {
        try {
            JsonObject obj = new JsonObject();
            obj.addProperty("type", "ROBOT_DELIVERY_EVENT");
            obj.addProperty("event", event);
            obj.addProperty("currentLeg", mCurrentQueueIndex + 1);
            obj.addProperty("totalLegs", mActiveDeliveryQueue.size());

            RobotBridgeServer server = RobotBridgeManager.getInstance().getServer();
            if (server != null) {
                server.broadcast(obj.toString());
            }
        } catch (Throwable ignored) {
        }
    }

    private int dpToPx(int dp) {
        float density = getResources().getDisplayMetrics().density;
        return Math.round((float) dp * density);
    }

    // =========================================================
    // PANEL VISIBILITY & NAVIGATION CONTROLLER
    // =========================================================

    private void hideAllContentPanels() {
        if (mPanelDeliveryConfig != null)
            mPanelDeliveryConfig.setVisibility(View.GONE);
        if (mPanelModeSwitch != null)
            mPanelModeSwitch.setVisibility(View.GONE);
        if (mPanelSettings != null)
            mPanelSettings.setVisibility(View.GONE);
        if (mPanelCruiseConfig != null)
            mPanelCruiseConfig.setVisibility(View.GONE);
        if (mPanelCruiseArrival != null)
            mPanelCruiseArrival.setVisibility(View.GONE);
        if (mPanelLanguageSelect != null)
            mPanelLanguageSelect.setVisibility(View.GONE);
        if (mPanelCollectionMode != null)
            mPanelCollectionMode.setVisibility(View.GONE);
    }

    private void restoreCurrentActiveModePanel() {
        hideAllContentPanels();
        switch (mCurrentActiveMode) {
            case MODE_COLLECTION:
                if (mPanelCollectionMode != null)
                    mPanelCollectionMode.setVisibility(View.VISIBLE);
                break;
            case MODE_CRUISE:
                if (mPanelCruiseConfig != null)
                    mPanelCruiseConfig.setVisibility(View.VISIBLE);
                break;
            case MODE_DELIVERY:
            case MODE_PROMO:
            default:
                if (mPanelDeliveryConfig != null)
                    mPanelDeliveryConfig.setVisibility(View.VISIBLE);
                break;
        }
    }

    // =========================================================
    // CHẾ ĐỘ Tuần Tra (MINIMALIST CRUISE ENGINE)
    // =========================================================

    private void switchActiveMode(int mode) {
        mCurrentActiveMode = mode;
        hideAllContentPanels();

        // Update tag indicators in mode switch panel
        if (mTagUsingTransport != null) {
            mTagUsingTransport.setVisibility(mode == MODE_DELIVERY ? View.VISIBLE : View.GONE);
        }
        if (mTagUsingCruise != null) {
            mTagUsingCruise.setVisibility(mode == MODE_CRUISE ? View.VISIBLE : View.GONE);
        }

        switch (mode) {
            case MODE_DELIVERY:
                if (mPanelDeliveryConfig != null)
                    mPanelDeliveryConfig.setVisibility(View.VISIBLE);
                TTSPlayer.playVietnameseText("Chế độ Vận chuyển", null);
                break;

            case MODE_CRUISE:
                if (mPanelCruiseConfig != null)
                    mPanelCruiseConfig.setVisibility(View.VISIBLE);
                rebuildCruiseStationChips();
                TTSPlayer.playVietnameseText("Chế độ Tuần Tra", null);
                break;

            case MODE_PROMO:
                if (mPanelDeliveryConfig != null)
                    mPanelDeliveryConfig.setVisibility(View.VISIBLE);
                TTSPlayer.playVietnameseText("Chế độ Khuyến mãi", null);
                Toast.makeText(getContext(), "Chế độ Khuyến mãi", Toast.LENGTH_SHORT).show();
                break;

            case MODE_COLLECTION:
                if (mPanelCollectionMode != null)
                    mPanelCollectionMode.setVisibility(View.VISIBLE);
                TTSPlayer.playVietnameseText("Đã vào chế độ thu thập. Sẵn sàng cho bộ sưu tập", null);
                break;
        }
    }

    private void showAutoChargeDialog() {
        if (getContext() == null)
            return;

        final Dialog dialog = new Dialog(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_auto_charge);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int w = (int) (getResources().getDisplayMetrics().widthPixels * 0.88f);
            dialog.getWindow().setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT);
        }

        TextView tvTitle = dialog.findViewById(R.id.tv_charge_dialog_title);
        TextView tvBattery = dialog.findViewById(R.id.tv_charge_battery_level);
        TextView tvDesc = dialog.findViewById(R.id.tv_charge_dialog_desc);
        Button btnCancel = dialog.findViewById(R.id.btn_cancel_charge);
        Button btnConfirm = dialog.findViewById(R.id.btn_confirm_charge);

        if (mIsEnglish) {
            if (tvTitle != null)
                tvTitle.setText("AUTO CHARGING DOCK");
            if (tvDesc != null)
                tvDesc.setText("Do you want to send the robot back to the charging dock now?");
            if (btnCancel != null)
                btnCancel.setText("Cancel");
            if (btnConfirm != null)
                btnConfirm.setText("⚡ Go to Dock");
        }

        if (tvBattery != null && mTvBatteryPill != null) {
            String batText = mTvBatteryPill.getText().toString();
            if (!TextUtils.isEmpty(batText)) {
                tvBattery.setText(mIsEnglish ? ("Battery: " + batText) : ("Pin hiện tại: " + batText));
            }
        }

        if (btnCancel != null) {
            btnCancel.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dialog.dismiss();
                }
            });
        }

        if (btnConfirm != null) {
            btnConfirm.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dialog.dismiss();
                    if (mIsEnglish) {
                        TTSPlayer.playEnglishText("Robot navigating to auto charging station", null);
                    } else {
                        TTSPlayer.playVietnameseText("Robot đang quay về trạm sạc tự động", null);
                    }
                    Toast.makeText(getContext(),
                            mIsEnglish ? "Navigating to Auto Charge Dock..." : "Đang về trạm sạc tự động...",
                            Toast.LENGTH_SHORT).show();
                    RobotApi.getInstance().startNaviToAutoChargeAction(0, 5 * Definition.MINUTE, new ActionListener() {
                        @Override
                        public void onResult(int status, String responseString) {
                            Log.i(TAG, "startNaviToAutoChargeAction result: " + status + " " + responseString);
                        }

                        @Override
                        public void onError(int errorCode, String errorString) {
                            Log.e(TAG, "startNaviToAutoChargeAction error: " + errorCode + " " + errorString);
                        }

                        @Override
                        public void onStatusUpdate(int status, String data) {
                        }
                    });
                }
            });
        }

        dialog.show();
    }

    private void setupLanguageSelectionHandlers() {
        View.OnClickListener langClick = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int id = v.getId();
                if (id == R.id.lang_item_vi) {
                    mIsEnglish = false;
                    applyLanguage(false, true);
                    Toast.makeText(getContext(), "Đã chuyển sang Tiếng Việt", Toast.LENGTH_SHORT).show();
                } else if (id == R.id.lang_item_en) {
                    mIsEnglish = true;
                    applyLanguage(true, true);
                    Toast.makeText(getContext(), "Switched to English", Toast.LENGTH_SHORT).show();
                } else if (id == R.id.lang_item_zh || id == R.id.lang_item_zht) {
                    Toast.makeText(getContext(), "已选择中文模式", Toast.LENGTH_SHORT).show();
                    TTSPlayer.playVietnameseText("Chế độ tiếng Trung", null);
                } else {
                    Toast.makeText(getContext(), "Đã chọn ngôn ngữ!", Toast.LENGTH_SHORT).show();
                }
                updateLanguageCheckmarks();
                restoreCurrentActiveModePanel();
            }
        };

        if (mLangItemVi != null)
            mLangItemVi.setOnClickListener(langClick);
        if (mLangItemEn != null)
            mLangItemEn.setOnClickListener(langClick);
        if (mLangItemZh != null)
            mLangItemZh.setOnClickListener(langClick);
        if (mLangItemZht != null)
            mLangItemZht.setOnClickListener(langClick);
        if (mLangItemJa != null)
            mLangItemJa.setOnClickListener(langClick);
        if (mLangItemKo != null)
            mLangItemKo.setOnClickListener(langClick);
        if (mLangItemTh != null)
            mLangItemTh.setOnClickListener(langClick);
        if (mLangItemId != null)
            mLangItemId.setOnClickListener(langClick);
        if (mLangItemDe != null)
            mLangItemDe.setOnClickListener(langClick);

        updateLanguageCheckmarks();
    }

    private void updateLanguageCheckmarks() {
        if (mIcCheckVi != null)
            mIcCheckVi.setVisibility(!mIsEnglish ? View.VISIBLE : View.GONE);
        if (mIcCheckEn != null)
            mIcCheckEn.setVisibility(mIsEnglish ? View.VISIBLE : View.GONE);
    }

    private void setupCollectionModeHandlers() {
        if (mBtnCollectionMenuDots != null) {
            mBtnCollectionMenuDots.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openLeftDrawer();
                }
            });
        }

        if (mBtnCollectionLocal != null) {
            mBtnCollectionLocal.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    TTSPlayer.playVietnameseText("Bắt đầu thu thập địa phương", null);
                    Toast.makeText(getContext(), "Đang tuần tra thu dọn bát đĩa...", Toast.LENGTH_SHORT).show();
                }
            });
        }

        if (mBtnCollectionWashroom != null) {
            mBtnCollectionWashroom.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    String standby = findStandbyStation();
                    TTSPlayer.playVietnameseText("Quay lại khu vực thu thập", null);
                    Toast.makeText(getContext(), "Quay lại khu vực thu thập...", Toast.LENGTH_SHORT).show();
                    mIsReturningHome = true;
                    mCurrentSpeed = (mSpeedReturn > 0.1f) ? mSpeedReturn : 0.6f;
                    navigateRobotTo(standby);
                }
            });
        }
    }

    private void setupCruiseControls() {
        if (mBtnCruiseBack != null) {
            mBtnCruiseBack.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (mPanelCruiseConfig != null)
                        mPanelCruiseConfig.setVisibility(View.GONE);
                    if (mPanelDeliveryConfig != null)
                        mPanelDeliveryConfig.setVisibility(View.VISIBLE);
                    mCurrentActiveMode = MODE_DELIVERY;
                }
            });
        }

        if (mTvCruiseModeBadge != null) {
            mTvCruiseModeBadge.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    hideAllContentPanels();
                    if (mPanelModeSwitch != null)
                        mPanelModeSwitch.setVisibility(View.VISIBLE);
                }
            });
        }

        if (mBtnCruiseSelectAll != null) {
            mBtnCruiseSelectAll.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    mCruiseSelectedStations.clear();
                    for (String s : mStationsList) {
                        if (!s.equalsIgnoreCase("Stand-by Point")) {
                            mCruiseSelectedStations.add(s);
                        }
                    }
                    rebuildCruiseStationChips();
                }
            });
        }

        if (mBtnCruiseClearAll != null) {
            mBtnCruiseClearAll.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    mCruiseSelectedStations.clear();
                    rebuildCruiseStationChips();
                }
            });
        }

        // Dwell Time buttons (10s, 20s, 30s)
        if (mBtnCruiseDwell10s != null) {
            mBtnCruiseDwell10s.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    setCruiseDwellTime(10);
                }
            });
        }
        if (mBtnCruiseDwell20s != null) {
            mBtnCruiseDwell20s.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    setCruiseDwellTime(20);
                }
            });
        }
        if (mBtnCruiseDwell30s != null) {
            mBtnCruiseDwell30s.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    setCruiseDwellTime(30);
                }
            });
        }

        // Loop buttons (1 vòng, 2 vòng, vô tận)
        if (mBtnCruiseLoop1 != null) {
            mBtnCruiseLoop1.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    setCruiseLoops(1);
                }
            });
        }
        if (mBtnCruiseLoop2 != null) {
            mBtnCruiseLoop2.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    setCruiseLoops(2);
                }
            });
        }
        if (mBtnCruiseLoopInfinite != null) {
            mBtnCruiseLoopInfinite.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    setCruiseLoops(-1);
                }
            });
        }

        // Start Cruise Button
        if (mBtnStartCruise != null) {
            mBtnStartCruise.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    startCruiseProcess();
                }
            });
        }

        // Active overlay controls
        if (mBtnCruiseNext != null) {
            mBtnCruiseNext.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    skipToNextCruiseStop();
                }
            });
        }

        if (mBtnCruisePauseResume != null) {
            mBtnCruisePauseResume.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    toggleCruisePauseResume();
                }
            });
        }

        if (mBtnCruiseFinish != null) {
            mBtnCruiseFinish.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    stopCruiseAndReturnHome();
                }
            });
        }

        if (mPanelCruiseArrival != null) {
            mPanelCruiseArrival.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    TTSPlayer.playVietnameseText("Cảm ơn quý khách!", null);
                }
            });
        }
    }

    private void setCruiseDwellTime(int seconds) {
        mCruiseDwellTimeSec = seconds;
        if (mBtnCruiseDwell10s != null) {
            mBtnCruiseDwell10s.setBackgroundResource(
                    seconds == 10 ? R.drawable.bg_btn_table_selected : R.drawable.bg_station_glass_button);
            mBtnCruiseDwell10s.setTextColor(seconds == 10 ? Color.WHITE : Color.parseColor("#94A3B8"));
        }
        if (mBtnCruiseDwell20s != null) {
            mBtnCruiseDwell20s.setBackgroundResource(
                    seconds == 20 ? R.drawable.bg_btn_table_selected : R.drawable.bg_station_glass_button);
            mBtnCruiseDwell20s.setTextColor(seconds == 20 ? Color.WHITE : Color.parseColor("#94A3B8"));
        }
        if (mBtnCruiseDwell30s != null) {
            mBtnCruiseDwell30s.setBackgroundResource(
                    seconds == 30 ? R.drawable.bg_btn_table_selected : R.drawable.bg_station_glass_button);
            mBtnCruiseDwell30s.setTextColor(seconds == 30 ? Color.WHITE : Color.parseColor("#94A3B8"));
        }
    }

    private void setCruiseLoops(int loops) {
        mCruiseTotalLoops = loops;
        if (mBtnCruiseLoop1 != null) {
            mBtnCruiseLoop1.setBackgroundResource(
                    loops == 1 ? R.drawable.bg_btn_table_selected : R.drawable.bg_station_glass_button);
            mBtnCruiseLoop1.setTextColor(loops == 1 ? Color.WHITE : Color.parseColor("#94A3B8"));
        }
        if (mBtnCruiseLoop2 != null) {
            mBtnCruiseLoop2.setBackgroundResource(
                    loops == 2 ? R.drawable.bg_btn_table_selected : R.drawable.bg_station_glass_button);
            mBtnCruiseLoop2.setTextColor(loops == 2 ? Color.WHITE : Color.parseColor("#94A3B8"));
        }
        if (mBtnCruiseLoopInfinite != null) {
            mBtnCruiseLoopInfinite.setBackgroundResource(
                    loops == -1 ? R.drawable.bg_btn_table_selected : R.drawable.bg_station_glass_button);
            mBtnCruiseLoopInfinite.setTextColor(loops == -1 ? Color.WHITE : Color.parseColor("#94A3B8"));
        }
    }

    private void rebuildCruiseStationChips() {
        if (mContainerCruiseStations == null || getContext() == null)
            return;
        mContainerCruiseStations.removeAllViews();

        int columns = 3;
        LinearLayout currentRow = null;
        int placedCount = 0;

        for (int i = 0; i < mStationsList.size(); i++) {
            final String stationName = mStationsList.get(i);
            if (stationName.equalsIgnoreCase("Stand-by Point"))
                continue;

            if (placedCount % columns == 0) {
                currentRow = new LinearLayout(getContext());
                currentRow.setOrientation(LinearLayout.HORIZONTAL);
                currentRow.setBaselineAligned(false);
                currentRow.setGravity(Gravity.CENTER_VERTICAL);
                currentRow.setLayoutParams(new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
                currentRow.setPadding(0, 0, 0, dpToPx(8));
                mContainerCruiseStations.addView(currentRow);
            }

            final boolean isSelected = mCruiseSelectedStations.contains(stationName);
            int orderIndex = isSelected ? (mCruiseSelectedStations.indexOf(stationName) + 1) : -1;

            final TextView chip = new TextView(getContext());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, dpToPx(46), 1.0f);
            lp.setMargins(dpToPx(4), 0, dpToPx(4), 0);
            lp.gravity = Gravity.CENTER_VERTICAL;
            chip.setLayoutParams(lp);
            chip.setGravity(Gravity.CENTER);
            chip.setTextSize(12);
            chip.setTypeface(null, Typeface.BOLD);
            chip.setMaxLines(2);
            chip.setEllipsize(TextUtils.TruncateAt.END);

            if (isSelected) {
                chip.setBackgroundResource(R.drawable.bg_btn_table_selected);
                chip.setTextColor(Color.WHITE);
                chip.setText("✔ [" + orderIndex + "] " + stationName);
            } else {
                chip.setBackgroundResource(R.drawable.bg_station_glass_button);
                chip.setTextColor(Color.parseColor("#BAE6FD"));
                chip.setText(stationName);
            }

            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (mCruiseSelectedStations.contains(stationName)) {
                        mCruiseSelectedStations.remove(stationName);
                    } else {
                        mCruiseSelectedStations.add(stationName);
                    }
                    rebuildCruiseStationChips();
                }
            });

            if (currentRow != null) {
                currentRow.addView(chip);
            }
            placedCount++;
        }

        // Fill remaining items in the last row for uniform layout
        if (currentRow != null && placedCount % columns != 0) {
            int remainder = columns - (placedCount % columns);
            for (int k = 0; k < remainder; k++) {
                View placeholder = new View(getContext());
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, dpToPx(46), 1.0f);
                plp.setMargins(dpToPx(4), 0, dpToPx(4), 0);
                plp.gravity = Gravity.CENTER_VERTICAL;
                placeholder.setLayoutParams(plp);
                placeholder.setVisibility(View.INVISIBLE);
                currentRow.addView(placeholder);
            }
        }

        if (placedCount == 0) {
            TextView emptyTv = new TextView(getContext());
            emptyTv.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(60)));
            emptyTv.setGravity(Gravity.CENTER);
            emptyTv.setText(mIsEnglish ? "No patrol tables found on current map" : "Chưa có điểm bàn nào trên bản đồ");
            emptyTv.setTextColor(Color.parseColor("#94A3B8"));
            emptyTv.setTextSize(13);
            mContainerCruiseStations.addView(emptyTv);
        }

        // Update Route Summary Text
        if (mTvCruiseRouteSummary != null) {
            if (mCruiseSelectedStations.isEmpty()) {
                mTvCruiseRouteSummary.setText(mIsEnglish ? "No patrol tables selected" : "Chưa chọn điểm tuần tra");
                mTvCruiseRouteSummary.setTextColor(Color.parseColor("#FCA5A5"));
            } else {
                StringBuilder sb = new StringBuilder();
                sb.append(mIsEnglish ? "Route: " : "Lộ trình: ");
                for (int i = 0; i < mCruiseSelectedStations.size(); i++) {
                    sb.append(mCruiseSelectedStations.get(i));
                    if (i < mCruiseSelectedStations.size() - 1) {
                        sb.append(" ➔ ");
                    }
                }
                sb.append(" (" + mCruiseSelectedStations.size() + (mIsEnglish ? " tables)" : " bàn)"));
                mTvCruiseRouteSummary.setText(sb.toString());
                mTvCruiseRouteSummary.setTextColor(Color.parseColor("#38BDF8"));
            }
        }
    }

    private void ensureCruiseLeftChargingPileIfNeeded(final Runnable onReady) {
        boolean isCharging = false;
        try {
            if (RobotApi.getInstance().isApiConnectedService()) {
                isCharging = RobotApi.getInstance().getChargeStatus();
            }
        } catch (Throwable ignored) {
        }

        if (!isCharging) {
            try {
                Context ctx = getContext();
                if (ctx != null) {
                    IntentFilter ifilter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
                    Intent bStatus = ctx.registerReceiver(null, ifilter);
                    if (bStatus != null) {
                        int status = bStatus.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                        isCharging = (status == BatteryManager.BATTERY_STATUS_CHARGING ||
                                status == BatteryManager.BATTERY_STATUS_FULL);
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        if (!isCharging) {
            try {
                if (RobotApi.getInstance().isApiConnectedService()) {
                    com.ainirobot.coreservice.client.actionbean.Pose p = RobotApi.getInstance().getCurrentPose();
                    if (p != null) {
                        JsonObject cp = RobotMapManager.getPlaceByName(mCurrentMap, "Charging Point");
                        if (cp == null) cp = RobotMapManager.getPlaceByName(mCurrentMap, "Charging Pole");
                        if (cp != null && cp.has("x") && cp.has("y")) {
                            double dx = p.getX() - cp.get("x").getAsDouble();
                            double dy = p.getY() - cp.get("y").getAsDouble();
                            if (Math.hypot(dx, dy) < 0.85) {
                                isCharging = true;
                                Log.i(TAG, "⚡ Robot is within 0.85m of Charging Point/Pole, treating as docked.");
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        if (!isCharging) {
            try {
                RobotApi.getInstance().stopNavigation(0);
                RobotApi.getInstance().stopAutoChargeAction(0, true);
            } catch (Throwable ignored) {
            }
            mHandler.postDelayed(onReady, 250);
            return;
        }

        Log.i(TAG, "⚡ Cruise start while docked in charging contacts. Auto-undocking...");
        if (getContext() != null) {
            Toast.makeText(getContext(), "⚡ Robot đang rời trạm sạc để tuần tra...", Toast.LENGTH_SHORT).show();
        }
        try {
            RobotApi.getInstance().stopAutoChargeAction(0, true);
            RobotApi.getInstance().stopChargingByApp();
            RobotApi.getInstance().stopCharge(0);
        } catch (Throwable t) {
            Log.w(TAG, "stopAutoChargeAction error: " + t.getMessage());
        }

        final java.util.concurrent.atomic.AtomicBoolean executed = new java.util.concurrent.atomic.AtomicBoolean(false);
        final Runnable finishUndock = new Runnable() {
            @Override
            public void run() {
                if (executed.compareAndSet(false, true)) {
                    onReady.run();
                }
            }
        };

        final Runnable timeoutRunnable = new Runnable() {
            @Override
            public void run() {
                if (executed.get()) return;
                Log.w(TAG, "leaveChargingPile timed out (6.5s). Driving forward 1.5s fallback...");
                try {
                    RobotApi.getInstance().stopChargingByApp();
                    RobotApi.getInstance().stopCharge(0);
                    RobotApi.getInstance().goForward(0, 0.4f, null);
                } catch (Throwable ignored) {
                }
                mHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            RobotApi.getInstance().stopMove(0, null);
                            RobotApi.getInstance().updateRadarStatus(0, true, null);
                        } catch (Throwable ignored) {}
                        finishUndock.run();
                    }
                }, 1500);
            }
        };

        mHandler.postDelayed(timeoutRunnable, 6500);

        mHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (executed.get()) return;
                try {
                    RobotApi.getInstance().leaveChargingPile(0, 0.5f, 0.5f, new CommandListener() {
                        @Override
                        public void onResult(int result, String message) {
                            Log.i(TAG, "Cruise leaveChargingPile onResult: " + result + ", msg=" + message);
                            mHandler.removeCallbacks(timeoutRunnable);
                            boolean failed = result < 0 || (message != null &&
                                    (message.toLowerCase(Locale.ROOT).contains("fail")
                                            || message.toLowerCase(Locale.ROOT).contains("error")));
                            if (failed) {
                                Log.w(TAG, "leaveChargingPile failed (" + result + "), driving forward 1.5s fallback...");
                                try {
                                    RobotApi.getInstance().stopChargingByApp();
                                    RobotApi.getInstance().stopCharge(0);
                                    RobotApi.getInstance().goForward(0, 0.4f, null);
                                } catch (Throwable ignored) {
                                }
                                mHandler.postDelayed(new Runnable() {
                                    @Override
                                    public void run() {
                                        try {
                                            RobotApi.getInstance().stopMove(0, null);
                                            RobotApi.getInstance().updateRadarStatus(0, true, null);
                                        } catch (Throwable ignored) {}
                                        finishUndock.run();
                                    }
                                }, 1500);
                            } else {
                                // Wait 2.5s so robot finishes physically rolling 0.5m off the charging contacts
                                mHandler.postDelayed(new Runnable() {
                                    @Override
                                    public void run() {
                                        boolean stillCharging = false;
                                        try {
                                            stillCharging = RobotApi.getInstance().getChargeStatus();
                                        } catch (Throwable ignored) {}
                                        if (stillCharging) {
                                            Log.w(TAG, "Still on charging contacts after leaveChargingPile, driving forward 1.5s...");
                                            try {
                                                RobotApi.getInstance().stopChargingByApp();
                                                RobotApi.getInstance().stopCharge(0);
                                                RobotApi.getInstance().goForward(0, 0.4f, null);
                                            } catch (Throwable ignored) {}
                                            mHandler.postDelayed(new Runnable() {
                                                @Override
                                                public void run() {
                                                    try {
                                                        RobotApi.getInstance().stopMove(0, null);
                                                        RobotApi.getInstance().updateRadarStatus(0, true, null);
                                                    } catch (Throwable ignored) {}
                                                    finishUndock.run();
                                                }
                                            }, 1500);
                                        } else {
                                            try {
                                                RobotApi.getInstance().updateRadarStatus(0, true, null);
                                            } catch (Throwable ignored) {}
                                            finishUndock.run();
                                        }
                                    }
                                }, 2500);
                            }
                        }
                    });
                } catch (Throwable t) {
                    Log.e(TAG, "Cruise leaveChargingPile exception: " + t.getMessage());
                    mHandler.removeCallbacks(timeoutRunnable);
                    try {
                        RobotApi.getInstance().goForward(0, 0.4f, null);
                    } catch (Throwable ignored) {
                    }
                    mHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                RobotApi.getInstance().stopMove(0, null);
                            } catch (Throwable ignored) {}
                            finishUndock.run();
                        }
                    }, 1500);
                }
            }
        }, 300);
    }

    private void startCruiseProcess() {
        if (mCruiseSelectedStations.isEmpty()) {
            Toast.makeText(getContext(), "Vui lòng chọn bàn tuần tra!", Toast.LENGTH_SHORT).show();
            TTSPlayer.playVietnameseText("Vui lòng chọn bàn để bắt đầu Tuần Tra!", null);
            return;
        }

        mIsCruising = true;
        mIsCruisePaused = false;
        mIsEmergencyStopped = false;
        mIsArrivedAtCruisePoint = false;
        mCruiseRemainingMillis = 0;
        mCruiseCurrentLoop = 1;
        mCruiseCurrentIndex = 0;

        initEmergencyListener();

        if (mPanelCruiseConfig != null)
            mPanelCruiseConfig.setVisibility(View.GONE);
        if (mOverlayCruising != null)
            mOverlayCruising.setVisibility(View.VISIBLE);
        startDeliveryAdSlideshow(mIvCruisingAdBanner);
        if (mPanelCruiseArrival != null)
            mPanelCruiseArrival.setVisibility(View.GONE);

        final String firstDest = mCruiseSelectedStations.get(0);
        TTSPlayer.playVietnameseText("Bắt đầu Tuần Tra tới " + firstDest, null);
        ensureCruiseLeftChargingPileIfNeeded(new Runnable() {
            @Override
            public void run() {
                if (!mIsCruising) return;
                navigateCruiseTo(firstDest);
            }
        });
    }

    private void navigateCruiseTo(final String dest) {
        mIsArrivedAtCruisePoint = false;
        if (mPanelCruiseArrival != null)
            mPanelCruiseArrival.setVisibility(View.INVISIBLE);
        if (mTvCruiseActiveCurrentDest != null) {
            mTvCruiseActiveCurrentDest.setText(dest.toUpperCase());
        }

        if (mTvCruiseActiveLoopInfo != null) {
            String loopText = (mCruiseTotalLoops == -1) ? ("Vòng " + mCruiseCurrentLoop)
                    : ("Vòng " + mCruiseCurrentLoop + "/" + mCruiseTotalLoops);
            mTvCruiseActiveLoopInfo
                    .setText(loopText + " • Điểm " + (mCruiseCurrentIndex + 1) + "/" + mCruiseSelectedStations.size());
        }

        if (mBtnCruisePauseResume != null) {
            mBtnCruisePauseResume.setText(mIsEnglish ? "Pause" : "Tạm dừng");
            mIsCruisePaused = false;
        }

        try {
            if (RobotApi.getInstance().isApiConnectedService()) {
                // Đảm bảo radar LiDAR luôn mở và hoạt động tốt
                try {
                    RobotApi.getInstance().updateRadarStatus(0, true, null);
                } catch (Throwable ignored) {
                }

                float speed = (mCruiseSpeed > 0.1f) ? mCruiseSpeed : 0.6f;
                try {
                    RobotApi.getInstance().setLineSpeed(0, String.format(Locale.US, "%.1f", speed), null);
                } catch (Throwable ignored) {
                }

                RobotApi.getInstance().startNavigation(0, dest, 0.75, (double) speed, 90 * 1000, new ActionListener() {
                    @Override
                    public void onResult(int status, String responseString) throws android.os.RemoteException {
                        if (status == Definition.RESULT_OK || "succeed".equalsIgnoreCase(responseString)) {
                            mHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    onArrivedAtCruiseStation(dest);
                                }
                            });
                        }
                    }

                    @Override
                    public void onError(int errorCode, String errorString) throws android.os.RemoteException {
                        Log.e(TAG, "Cruise nav error: " + errorCode + " " + errorString);
                        mHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (errorCode == Definition.ERROR_IN_DESTINATION || errorCode == -113) {
                                    Log.i(TAG, "Cruise robot already in destination (-113) to " + dest
                                            + ", marking arrived!");
                                    if (mIsCruising && !mIsCruisePaused) {
                                        onArrivedAtCruiseStation(dest);
                                    }
                                    return;
                                }
                                if (mIsCruising && !mIsCruisePaused) {
                                    if (getContext() != null) {
                                        Toast.makeText(getContext(),
                                                "⚠️ Lỗi tuần tra (" + errorCode + "): " + errorString,
                                                Toast.LENGTH_SHORT).show();
                                    }
                                    checkEmergencyStatusAndRecover(dest);
                                }
                            }
                        });
                    }

                    @Override
                    public void onStatusUpdate(int status, String data) throws android.os.RemoteException {
                        Log.d(TAG, "Cruise nav onStatusUpdate: " + status + " data: " + data);
                    }
                });
            } else {
                // Emulation fallback
                mHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (mIsCruising && !mIsCruisePaused && !mIsEmergencyStopped) {
                            onArrivedAtCruiseStation(dest);
                        }
                    }
                }, 3500);
            }
        } catch (Throwable t) {
            Log.e(TAG, "navigateCruiseTo error: " + t.getMessage());
            mHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (mIsCruising && !mIsCruisePaused && !mIsEmergencyStopped)
                        onArrivedAtCruiseStation(dest);
                }
            }, 3500);
        }
    }

    private void checkEmergencyStatusAndRecover(final String dest) {
        if (!mIsCruising || mIsCruisePaused)
            return;

        try {
            if (RobotApi.getInstance().isApiConnectedService()) {
                RobotApi.getInstance().getEmergencyStatus(0, new CommandListener() {
                    @Override
                    public void onResult(int status, String responseString) {
                        Log.i(TAG,
                                "checkEmergencyStatusAndRecover onResult: " + status + ", response: " + responseString);
                        boolean isEmergency = false;
                        if (!TextUtils.isEmpty(responseString)) {
                            String lower = responseString.toLowerCase(Locale.ROOT);
                            if (lower.contains("true") || lower.contains("press") || lower.contains("emergency")) {
                                isEmergency = true;
                            }
                        }
                        if (isEmergency) {
                            mIsEmergencyStopped = true;
                            mHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (mBtnCruisePauseResume != null && mIsCruising) {
                                        mBtnCruisePauseResume.setText(mIsEnglish ? "Resume" : "Tiếp tục");
                                    }
                                    TTSPlayer.playVietnameseText("Robot tạm dừng do nút dừng khẩn cấp.", null);
                                }
                            });
                        } else if (!mIsEmergencyStopped) {
                            // Retry after short delay if temporary obstacle
                            mHandler.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (mIsCruising && !mIsCruisePaused && !mIsEmergencyStopped) {
                                        Log.i(TAG, "Retrying cruise navigation to " + dest);
                                        navigateCruiseTo(dest);
                                    }
                                }
                            }, 3000);
                        }
                    }

                    @Override
                    public void onError(int errorCode, String errorString) {
                        if (mIsCruising && !mIsCruisePaused && !mIsEmergencyStopped) {
                            mHandler.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    if (mIsCruising && !mIsCruisePaused && !mIsEmergencyStopped) {
                                        navigateCruiseTo(dest);
                                    }
                                }
                            }, 3000);
                        }
                    }

                    @Override
                    public void onStatusUpdate(int status, String data) {
                    }
                });
                return;
            }
        } catch (Throwable t) {
            Log.e(TAG, "checkEmergencyStatusAndRecover exception: " + t.getMessage());
        }

        if (mIsCruising && !mIsCruisePaused && !mIsEmergencyStopped) {
            mHandler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (mIsCruising && !mIsCruisePaused && !mIsEmergencyStopped) {
                        navigateCruiseTo(dest);
                    }
                }
            }, 3000);
        }
    }

    private void onArrivedAtCruiseStation(final String dest) {
        if (!mIsCruising)
            return;

        mIsArrivedAtCruisePoint = true;
        if (mPanelCruiseArrival != null)
            mPanelCruiseArrival.setVisibility(View.VISIBLE);
        if (mTvCruiseArrivalStation != null) {
            mTvCruiseArrivalStation.setText(dest != null ? dest.toUpperCase() : "");
        }

        // Voice announcement: Short, informative announcement
        TTSPlayer.playVietnameseText("Đã đến " + dest, null);

        if (mCruiseDwellTimeSec > 0) {
            startCruiseCountdown(mCruiseDwellTimeSec * 1000L);
        } else {
            mCruiseRemainingMillis = 0;
            if (mTvCruiseCountdown != null) {
                mTvCruiseCountdown.setText(mIsEnglish ? "Tap Next" : "Bấm Đi tiếp");
            }
        }
    }

    private void startCruiseCountdown(long millis) {
        if (mCruiseArrivalTimer != null) {
            mCruiseArrivalTimer.cancel();
            mCruiseArrivalTimer = null;
        }
        if (millis <= 0) {
            if (mTvCruiseCountdown != null) {
                mTvCruiseCountdown.setText(mIsEnglish ? "Tap Next" : "Bấm Đi tiếp");
            }
            return;
        }

        mCruiseRemainingMillis = millis;
        mCruiseArrivalTimer = new CountDownTimer(millis, 1000) {
            @Override
            public void onTick(long millisUntilFinished) {
                mCruiseRemainingMillis = millisUntilFinished;
                if (mTvCruiseCountdown != null) {
                    int secLeft = (int) Math.ceil(millisUntilFinished / 1000.0);
                    mTvCruiseCountdown.setText(secLeft + "s");
                }
            }

            @Override
            public void onFinish() {
                mCruiseRemainingMillis = 0;
                mIsArrivedAtCruisePoint = false;
                skipToNextCruiseStop();
            }
        }.start();
    }

    private void skipToNextCruiseStop() {
        if (mCruiseArrivalTimer != null) {
            mCruiseArrivalTimer.cancel();
            mCruiseArrivalTimer = null;
        }
        mIsArrivedAtCruisePoint = false;
        mCruiseRemainingMillis = 0;

        if (!mIsCruising)
            return;

        mCruiseCurrentIndex++;
        if (mCruiseCurrentIndex < mCruiseSelectedStations.size()) {
            String nextDest = mCruiseSelectedStations.get(mCruiseCurrentIndex);
            navigateCruiseTo(nextDest);
        } else {
            // Completed current loop!
            if (mCruiseTotalLoops == -1 || mCruiseCurrentLoop < mCruiseTotalLoops) {
                mCruiseCurrentLoop++;
                mCruiseCurrentIndex = 0;
                String loopNextDest = mCruiseSelectedStations.get(0);
                TTSPlayer.playVietnameseText("Bắt đầu vòng Tuần Tra tiếp theo.", null);
                navigateCruiseTo(loopNextDest);
            } else {
                // Completed all loops!
                com.ainirobot.robotos.cloud.CloudRobotManager.getInstance()
                        .sendTaskCompleted("CRUISE", "COMPLETED", "Hoàn tất tuyến tuần tra");
                TTSPlayer.playVietnameseText("Hoàn tất Tuần Tra. Robot quay về vị trí chờ.", null);
                stopCruiseAndReturnHome();
            }
        }
    }

    private void toggleCruisePauseResume() {
        if (!mIsCruising)
            return;
        mIsCruisePaused = !mIsCruisePaused;
        if (mIsCruisePaused) {
            if (mBtnCruisePauseResume != null)
                mBtnCruisePauseResume.setText(mIsEnglish ? "Resume" : "Tiếp tục");
            try {
                if (RobotApi.getInstance().isApiConnectedService()) {
                    RobotApi.getInstance().stopNavigation(0);
                    RobotApi.getInstance().stopMove(0, null);
                }
            } catch (Throwable ignored) {
            }
            if (mCruiseArrivalTimer != null) {
                mCruiseArrivalTimer.cancel();
            }
            TTSPlayer.playVietnameseText("Tạm dừng Tuần Tra.", null);
        } else {
            if (mBtnCruisePauseResume != null)
                mBtnCruisePauseResume.setText(mIsEnglish ? "Pause" : "Tạm dừng");
            TTSPlayer.playVietnameseText("Tiếp tục Tuần Tra.", null);

            if (mIsArrivedAtCruisePoint) {
                if (mCruiseRemainingMillis > 1000) {
                    startCruiseCountdown(mCruiseRemainingMillis);
                } else {
                    skipToNextCruiseStop();
                }
            } else {
                if (mCruiseCurrentIndex < mCruiseSelectedStations.size()) {
                    final String targetDest = mCruiseSelectedStations.get(mCruiseCurrentIndex);
                    mHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (mIsCruising && !mIsCruisePaused && !mIsEmergencyStopped) {
                                navigateCruiseTo(targetDest);
                            }
                        }
                    }, 300);
                }
            }
        }
    }

    private boolean mIsMultiDelivering = false;
    private final java.util.List<String> mMultiDeliveryStops = new java.util.ArrayList<>();
    private int mMultiDeliveryIndex = 0;
    private boolean mMultiDeliveryReturnStandby = true;
    private int mMultiDeliveryDwellSec = 8;

    private void handleCloudMultiDelivery(final String parameter) {
        if (TextUtils.isEmpty(parameter)) return;
        try {
            org.json.JSONObject json = new org.json.JSONObject(parameter);
            org.json.JSONArray arr = json.optJSONArray("stops");
            java.util.List<String> stops = new java.util.ArrayList<>();
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    String s = arr.optString(i, "").trim();
                    if (!TextUtils.isEmpty(s)) stops.add(s);
                }
            }
            if (stops.isEmpty()) {
                Toast.makeText(getContext(), "⚠️ Chuỗi giao hàng đa điểm trống", Toast.LENGTH_SHORT).show();
                return;
            }
            mMultiDeliveryStops.clear();
            mMultiDeliveryStops.addAll(stops);
            mMultiDeliveryIndex = 0;
            mMultiDeliveryReturnStandby = json.optBoolean("returnStandby", true);
            mMultiDeliveryDwellSec = Math.max(0, json.optInt("dwellSeconds", 8));
            mIsMultiDelivering = true;
            mIsCruising = false;

            Toast.makeText(getContext(), "📦 Bắt đầu giao đa điểm (" + stops.size() + " bàn)", Toast.LENGTH_SHORT).show();
            TTSPlayer.playVietnameseText("Bắt đầu giao hàng đa điểm tới " + stops.get(0), null);

            ensureCruiseLeftChargingPileIfNeeded(new Runnable() {
                @Override
                public void run() {
                    if (!mIsMultiDelivering) return;
                    navigateNextMultiDeliveryStop();
                }
            });
        } catch (Throwable t) {
            Log.e(TAG, "handleCloudMultiDelivery error: " + t.getMessage());
        }
    }

    private void navigateNextMultiDeliveryStop() {
        if (!mIsMultiDelivering) return;
        if (mMultiDeliveryIndex >= mMultiDeliveryStops.size()) {
            mIsMultiDelivering = false;
            com.ainirobot.robotos.cloud.CloudRobotManager.getInstance()
                    .sendTaskCompleted("NAVIGATE", "COMPLETED", "Hoàn tất giao hàng đa điểm");
            if (mMultiDeliveryReturnStandby) {
                final String standby = findStandbyStation();
                TTSPlayer.playVietnameseText("Đã giao xong tất cả các bàn, robot quay về " + standby, null);
                try {
                    if (RobotApi.getInstance().isApiConnectedService()) {
                        float speed = (mSpeedReturn > 0.1f) ? mSpeedReturn : 0.6f;
                        RobotApi.getInstance().startNavigation(0, standby, 0.75, (double) speed, 90 * 1000, new ActionListener() {
                            @Override public void onResult(int status, String responseString) {}
                            @Override public void onError(int errorCode, String errorString) {}
                            @Override public void onStatusUpdate(int status, String data) {}
                        });
                    }
                } catch (Throwable ignored) {}
            } else {
                TTSPlayer.playVietnameseText("Đã hoàn tất giao hàng đa điểm", null);
            }
            return;
        }

        final String stop = mMultiDeliveryStops.get(mMultiDeliveryIndex);
        Toast.makeText(getContext(), "📦 Điểm " + (mMultiDeliveryIndex + 1) + "/" + mMultiDeliveryStops.size() + ": " + stop, Toast.LENGTH_SHORT).show();
        try {
            if (RobotApi.getInstance().isApiConnectedService()) {
                float speed = (mCruiseSpeed > 0.1f) ? mCruiseSpeed : 0.6f;
                RobotApi.getInstance().updateRadarStatus(0, true, null);
                RobotApi.getInstance().setLineSpeed(0, String.format(Locale.US, "%.1f", speed), null);
                RobotApi.getInstance().startNavigation(0, stop, 0.75, (double) speed, 90 * 1000, new ActionListener() {
                    @Override
                    public void onResult(int status, String responseString) {
                        mHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (!mIsMultiDelivering) return;
                                TTSPlayer.playVietnameseText("Đã tới " + stop + ", mời quý khách nhận đồ!", null);
                                Toast.makeText(getContext(), "✅ Đã tới " + stop + " (chờ " + mMultiDeliveryDwellSec + "s)", Toast.LENGTH_SHORT).show();
                                mHandler.postDelayed(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (!mIsMultiDelivering) return;
                                        mMultiDeliveryIndex++;
                                        navigateNextMultiDeliveryStop();
                                    }
                                }, mMultiDeliveryDwellSec * 1000L);
                            }
                        });
                    }

                    @Override
                    public void onError(int errorCode, String errorString) {
                        mHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (!mIsMultiDelivering) return;
                                if (errorCode == Definition.ERROR_IN_DESTINATION || errorCode == -113) {
                                    TTSPlayer.playVietnameseText("Đã tới " + stop + ", mời quý khách nhận đồ!", null);
                                    mHandler.postDelayed(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (!mIsMultiDelivering) return;
                                            mMultiDeliveryIndex++;
                                            navigateNextMultiDeliveryStop();
                                        }
                                    }, mMultiDeliveryDwellSec * 1000L);
                                } else {
                                    Toast.makeText(getContext(), "⚠️ Bỏ qua " + stop + " (lỗi " + errorCode + ")", Toast.LENGTH_SHORT).show();
                                    mMultiDeliveryIndex++;
                                    navigateNextMultiDeliveryStop();
                                }
                            }
                        });
                    }

                    @Override
                    public void onStatusUpdate(int status, String data) {}
                });
            }
        } catch (Throwable t) {
            Log.e(TAG, "navigateNextMultiDeliveryStop error: " + t.getMessage());
        }
    }

    private void returnToChargingStationFromCloud() {
        mIsCruising = false;
        mIsCruisePaused = false;
        mIsArrivedAtCruisePoint = false;
        mIsMultiDelivering = false;
        if (mCruiseArrivalTimer != null) {
            mCruiseArrivalTimer.cancel();
            mCruiseArrivalTimer = null;
        }

        stopDeliveryAdSlideshow();
        if (mOverlayCruising != null)
            mOverlayCruising.setVisibility(View.GONE);
        if (mPanelCruiseConfig != null)
            mPanelCruiseConfig.setVisibility(View.VISIBLE);

        boolean isCharging = false;
        try {
            if (RobotApi.getInstance().isApiConnectedService()) {
                isCharging = RobotApi.getInstance().getChargeStatus();
            }
        } catch (Throwable ignored) {
        }
        if (!isCharging) {
            try {
                Context ctx = getContext();
                if (ctx != null) {
                    IntentFilter ifilter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
                    Intent bStatus = ctx.registerReceiver(null, ifilter);
                    if (bStatus != null) {
                        int status = bStatus.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                        isCharging = (status == BatteryManager.BATTERY_STATUS_CHARGING);
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        if (isCharging) {
            TTSPlayer.playVietnameseText("Robot đang ở trạm sạc pin.", null);
            if (getContext() != null) {
                Toast.makeText(getContext(), "⚡ Robot đang ở trạm sạc pin.", Toast.LENGTH_SHORT).show();
            }
            return;
        }

        try {
            if (RobotApi.getInstance().isApiConnectedService()) {
                RobotApi.getInstance().stopNavigation(0);
                RobotApi.getInstance().stopMove(0, null);
                RobotApi.getInstance().stopAutoChargeAction(0, true);
                RobotApi.getInstance().updateRadarStatus(0, true, null);
            }
        } catch (Throwable ignored) {
        }

        TTSPlayer.playVietnameseText("Robot đang quay về trạm sạc tự động", null);
        if (getContext() != null) {
            Toast.makeText(getContext(), "⚡ Đang về trạm sạc tự động...", Toast.LENGTH_SHORT).show();
        }

        mHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    if (RobotApi.getInstance().isApiConnectedService()) {
                        int ret = RobotApi.getInstance().startNaviToAutoChargeAction(0, 5 * Definition.MINUTE, new ActionListener() {
                            @Override
                            public void onResult(int status, String responseString) {
                                Log.i(TAG, "Cloud returnToChargingStation onResult: " + status + " " + responseString);
                            }

                            @Override
                            public void onError(int errorCode, String errorString) {
                                Log.e(TAG, "Cloud returnToChargingStation onError: " + errorCode + " " + errorString);
                                mHandler.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (getContext() != null) {
                                            Toast.makeText(getContext(),
                                                    "⚠️ Chuyển sang điều hướng tới Charging Point (" + errorCode + ")...",
                                                    Toast.LENGTH_SHORT).show();
                                        }
                                        fallbackNavigateToChargePointFromCloud();
                                    }
                                });
                            }

                            @Override
                            public void onStatusUpdate(int status, String data) {
                            }
                        });
                        if (ret < 0) {
                            Log.w(TAG, "startNaviToAutoChargeAction rejected (" + ret + "), falling back to Charging Point...");
                            fallbackNavigateToChargePointFromCloud();
                        }
                    }
                } catch (Throwable t) {
                    Log.e(TAG, "Cloud returnToChargingStation exception: " + t.getMessage());
                    fallbackNavigateToChargePointFromCloud();
                }
            }
        }, 300);
    }

    private void fallbackNavigateToChargePointFromCloud() {
        try {
            if (!RobotApi.getInstance().isApiConnectedService()) return;
            String target = "Charging Point";
            if (RobotMapManager.getPlaceByName(mCurrentMap, "Charging Point") == null
                    && RobotMapManager.getPlaceByName(mCurrentMap, "Charging Pole") != null) {
                target = "Charging Pole";
            }
            RobotApi.getInstance().startNavigation(0, target, 0.75, 0.5, 90 * 1000, new ActionListener() {
                @Override
                public void onResult(int status, String responseString) {
                    Log.i(TAG, "Fallback Charging Point onResult: " + status + " " + responseString);
                }
                @Override
                public void onError(int errorCode, String errorString) {
                    Log.e(TAG, "Fallback Charging Point onError: " + errorCode + " " + errorString);
                }
                @Override
                public void onStatusUpdate(int status, String data) {}
            });
        } catch (Throwable t) {
            Log.e(TAG, "fallbackNavigateToChargePointFromCloud error: " + t.getMessage());
        }
    }

    private void stopCruiseAndReturnHome() {
        mIsCruising = false;
        mIsCruisePaused = false;
        mIsArrivedAtCruisePoint = false;
        if (mCruiseArrivalTimer != null) {
            mCruiseArrivalTimer.cancel();
            mCruiseArrivalTimer = null;
        }

        try {
            if (RobotApi.getInstance().isApiConnectedService()) {
                RobotApi.getInstance().stopNavigation(0);
                RobotApi.getInstance().stopMove(0, null);
            }
        } catch (Throwable ignored) {
        }

        stopDeliveryAdSlideshow();
        if (mOverlayCruising != null)
            mOverlayCruising.setVisibility(View.GONE);
        if (mPanelCruiseConfig != null)
            mPanelCruiseConfig.setVisibility(View.VISIBLE);

        final String homeStation = findStandbyStation();
        TTSPlayer.playVietnameseText("Dừng Tuần Tra. Robot quay về " + homeStation, null);

        mHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    if (RobotApi.getInstance().isApiConnectedService()) {
                        try {
                            RobotApi.getInstance().updateRadarStatus(0, true, null);
                        } catch (Throwable ignored) {
                        }

                        float speed = (mSpeedReturn > 0.1f) ? mSpeedReturn : 0.6f;
                        try {
                            RobotApi.getInstance().setLineSpeed(0, String.format(Locale.US, "%.1f", speed), null);
                        } catch (Throwable ignored) {
                        }

                        RobotApi.getInstance().startNavigation(0, homeStation, 0.75, (double) speed, 90 * 1000,
                                new ActionListener() {
                                    @Override
                                    public void onResult(int status, String responseString)
                                            throws android.os.RemoteException {
                                        if (status == Definition.RESULT_OK
                                                || "succeed".equalsIgnoreCase(responseString)) {
                                            TTSPlayer.playVietnameseText("Robot đã trở về vị trí chờ.", null);
                                        }
                                    }

                                    @Override
                                    public void onError(int errorCode, String errorString)
                                            throws android.os.RemoteException {
                                        Log.e(TAG, "Return to standby error: " + errorCode + " " + errorString);
                                        if (errorCode == Definition.ERROR_IN_DESTINATION || errorCode == -113) {
                                            mHandler.post(new Runnable() {
                                                @Override
                                                public void run() {
                                                    TTSPlayer.playVietnameseText("Robot đã ở ngay vị trí chờ.", null);
                                                }
                                            });
                                        }
                                    }

                                    @Override
                                    public void onStatusUpdate(int status, String data)
                                            throws android.os.RemoteException {
                                    }
                                });
                    }
                } catch (Throwable t) {
                    Log.e(TAG, "startNavigation to standby exception: " + t.getMessage());
                }
            }
        }, 400);
    }

    private void initEmergencyListener() {
        if (mEmergencyListener != null) {
            try {
                if (RobotApi.getInstance().isApiConnectedService()) {
                    RobotApi.getInstance().registerStatusListener(Definition.STATUS_EMERGENCY, mEmergencyListener);
                }
            } catch (Throwable ignored) {
            }
            return;
        }

        mEmergencyListener = new StatusListener() {
            @Override
            public void onStatusUpdate(String type, final String data) throws RemoteException {
                Log.i(TAG, "Emergency StatusListener onStatusUpdate: type=" + type + ", data=" + data);
                if (mHandler != null) {
                    mHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            handleEmergencyStatusUpdate(data);
                        }
                    });
                }
            }
        };

        try {
            if (RobotApi.getInstance().isApiConnectedService()) {
                RobotApi.getInstance().registerStatusListener(Definition.STATUS_EMERGENCY, mEmergencyListener);
                Log.i(TAG, "Registered STATUS_EMERGENCY listener successfully.");
            }
        } catch (Throwable t) {
            Log.e(TAG, "Error registering STATUS_EMERGENCY listener: " + t.getMessage());
        }
    }

    private void handleEmergencyStatusUpdate(String data) {
        Log.i(TAG, "handleEmergencyStatusUpdate raw: " + data);
        boolean isPressed = false;
        boolean isReleased = false;

        if (!TextUtils.isEmpty(data)) {
            String lower = data.toLowerCase(Locale.ROOT);
            if (lower.contains("req_emergency_press") || lower.contains("\"press\":true")
                    || lower.contains("\"status\":true") || lower.contains("press")) {
                isPressed = true;
            } else if (lower.contains("req_emergency_release") || lower.contains("\"press\":false")
                    || lower.contains("\"status\":false") || lower.contains("release")) {
                isReleased = true;
            }
        }

        if (isPressed) {
            mIsEmergencyStopped = true;
            Log.w(TAG, "EMERGENCY BUTTON PRESSED!");
            // 1. Dừng đếm ngược nếu đang dừng ở bàn
            if (mCruiseArrivalTimer != null) {
                mCruiseArrivalTimer.cancel();
            }
            // 2. Dừng ngay lập tức điều hướng và bánh xe
            try {
                if (RobotApi.getInstance().isApiConnectedService()) {
                    RobotApi.getInstance().stopNavigation(0);
                    RobotApi.getInstance().stopMove(0, null);
                }
            } catch (Throwable ignored) {
            }

            // 3. Cập nhật UI
            if (mBtnCruisePauseResume != null && mIsCruising) {
                mBtnCruisePauseResume.setText(mIsEnglish ? "Resume" : "Tiếp tục");
            }
            TTSPlayer.playVietnameseText("Đã kích hoạt dừng khẩn cấp.", null);
        } else if (isReleased) {
            Log.w(TAG, "EMERGENCY BUTTON RELEASED!");
            mIsEmergencyStopped = false;
            TTSPlayer.playVietnameseText("Nút khẩn cấp đã mở.", null);

            if (mIsCruising && !mIsCruisePaused) {
                // Tự động tiếp tục hành trình Tuần Tra sau khi mở nút khẩn cấp
                if (mBtnCruisePauseResume != null) {
                    mBtnCruisePauseResume.setText(mIsEnglish ? "Pause" : "Tạm dừng");
                }
                mHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (mIsCruising && !mIsCruisePaused && !mIsEmergencyStopped) {
                            if (mIsArrivedAtCruisePoint) {
                                TTSPlayer.playVietnameseText("Tiếp tục Tuần Tra.", null);
                                if (mCruiseRemainingMillis > 1000) {
                                    startCruiseCountdown(mCruiseRemainingMillis);
                                } else {
                                    skipToNextCruiseStop();
                                }
                            } else {
                                if (mCruiseCurrentIndex < mCruiseSelectedStations.size()) {
                                    String target = mCruiseSelectedStations.get(mCruiseCurrentIndex);
                                    TTSPlayer.playVietnameseText("Tiếp tục Tuần Tra tới " + target, null);
                                    navigateCruiseTo(target);
                                }
                            }
                        }
                    }
                }, 1200); // Đợi 1.2s cho driver động cơ hồi phục nguồn
            }
        }
    }

    // =========================================================
    // QUICK LANGUAGE SWITCHER (TIẾNG VIỆT / ENGLISH)
    // =========================================================

    private void showLanguageSelectDialog() {
        if (getContext() == null)
            return;

        final android.app.Dialog dialog = new android.app.Dialog(getContext());
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

        LinearLayout root = new LinearLayout(getContext());
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);

        // Futuristic frosted dark container
        android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable();
        gd.setColor(0xF00D1527);
        gd.setStroke(dpToPx(1.5f), 0xFF00E5FF);
        gd.setCornerRadius(dpToPx(16));
        root.setBackground(gd);
        root.setPadding(dpToPx(24), dpToPx(22), dpToPx(24), dpToPx(24));

        // Header Title
        TextView tvTitle = new TextView(getContext());
        tvTitle.setText(mIsEnglish ? "🌐 SELECT LANGUAGE" : "🌐 CHỌN NGÔN NGỮ");
        tvTitle.setTextColor(0xFF00E5FF);
        tvTitle.setTextSize(16);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setGravity(Gravity.CENTER);
        tvTitle.setPadding(0, 0, 0, dpToPx(6));
        root.addView(tvTitle);

        TextView tvSub = new TextView(getContext());
        tvSub.setText(mIsEnglish ? "Switch instant language for Robot UI & Speech"
                : "Chuyển đổi ngôn ngữ hiển thị & giọng nói");
        tvSub.setTextColor(0xFF94A3B8);
        tvSub.setTextSize(11);
        tvSub.setGravity(Gravity.CENTER);
        tvSub.setPadding(0, 0, 0, dpToPx(18));
        root.addView(tvSub);

        // Option 1: Tiếng Việt Button
        Button btnVi = new Button(getContext());
        btnVi.setText(!mIsEnglish ? "🇻🇳 Tiếng Việt  (Đang chọn)" : "🇻🇳 Tiếng Việt");
        btnVi.setTextColor(!mIsEnglish ? 0xFFFFFFFF : 0xFFBAE6FD);
        btnVi.setTextSize(15);
        btnVi.setTypeface(Typeface.DEFAULT_BOLD);

        android.graphics.drawable.GradientDrawable gdVi = new android.graphics.drawable.GradientDrawable();
        gdVi.setColor(!mIsEnglish ? 0xFF0284C7 : 0xFF17253D);
        gdVi.setStroke(dpToPx(1.2f), !mIsEnglish ? 0xFF00E5FF : 0xFF1E2D4A);
        gdVi.setCornerRadius(dpToPx(12));
        btnVi.setBackground(gdVi);

        LinearLayout.LayoutParams lpVi = new LinearLayout.LayoutParams(dpToPx(260), dpToPx(50));
        lpVi.setMargins(0, 0, 0, dpToPx(12));
        btnVi.setLayoutParams(lpVi);
        btnVi.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                applyLanguage(false, true);
                dialog.dismiss();
            }
        });
        root.addView(btnVi);

        // Option 2: English Button
        Button btnEn = new Button(getContext());
        btnEn.setText(mIsEnglish ? "🇬🇧 English  (Selected ✔)" : "🇬🇧 English");
        btnEn.setTextColor(mIsEnglish ? 0xFFFFFFFF : 0xFFBAE6FD);
        btnEn.setTextSize(15);
        btnEn.setTypeface(Typeface.DEFAULT_BOLD);

        android.graphics.drawable.GradientDrawable gdEn = new android.graphics.drawable.GradientDrawable();
        gdEn.setColor(mIsEnglish ? 0xFF0284C7 : 0xFF17253D);
        gdEn.setStroke(dpToPx(1.2f), mIsEnglish ? 0xFF00E5FF : 0xFF1E2D4A);
        gdEn.setCornerRadius(dpToPx(12));
        btnEn.setBackground(gdEn);

        LinearLayout.LayoutParams lpEn = new LinearLayout.LayoutParams(dpToPx(260), dpToPx(50));
        lpEn.setMargins(0, 0, 0, dpToPx(16));
        btnEn.setLayoutParams(lpEn);
        btnEn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                applyLanguage(true, true);
                dialog.dismiss();
            }
        });
        root.addView(btnEn);

        // Close Button
        TextView btnClose = new TextView(getContext());
        btnClose.setText(mIsEnglish ? "Close" : "Đóng");
        btnClose.setTextColor(0xFF64748B);
        btnClose.setTextSize(13);
        btnClose.setTypeface(Typeface.DEFAULT_BOLD);
        btnClose.setGravity(Gravity.CENTER);
        btnClose.setPadding(dpToPx(16), dpToPx(8), dpToPx(16), dpToPx(8));
        btnClose.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        root.addView(btnClose);

        dialog.setContentView(root);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        }
        dialog.show();
    }

    private int dpToPx(float dp) {
        float density = getResources().getDisplayMetrics().density;
        return Math.round(dp * density);
    }

    private void applyLanguage(boolean isEnglish, boolean speakGreeting) {
        mIsEnglish = isEnglish;

        try {
            if (getContext() != null) {
                SharedPreferences sp = getContext().getSharedPreferences("lehoang_prefs", Context.MODE_PRIVATE);
                sp.edit().putBoolean(PREF_KEY_LANGUAGE_IS_EN, isEnglish).apply();
            }
        } catch (Throwable ignored) {
        }

        // 1. Language button top status bar (bỏ lá cờ, chỉ để VI hoặc EN)
        if (mBtnLanguage != null) {
            mBtnLanguage.setText(isEnglish ? "EN" : "VI");
        }

        // 2. Tray Badges
        if (mTvBadgeTray1 != null)
            mTvBadgeTray1.setText(isEnglish ? "TRAY 1" : "TẦNG 1");
        if (mTvBadgeTray2 != null)
            mTvBadgeTray2.setText(isEnglish ? "TRAY 2" : "TẦNG 2");
        if (mTvBadgeTray3 != null)
            mTvBadgeTray3.setText(isEnglish ? "TRAY 3" : "TẦNG 3");

        // 3. Station Section Header & Floor Tabs
        if (mTvHeaderDestinations != null) {
            mTvHeaderDestinations.setText(isEnglish ? "Please select:" : "Vui lòng chọn:");
        }
        refreshFloorTabsUi();

        // 4. Delivery Action Buttons
        if (mBtnSlowDelivery != null) {
            mBtnSlowDelivery.setText(isEnglish ? "\"Slow Delivery\"" : "\"Giao hàng chậm\"");
        }
        if (mBtnFastDelivery != null) {
            mBtnFastDelivery.setText(isEnglish ? "\"Fast Delivery\"" : "\"Giao hàng nhanh\"");
        }

        // 5. Localization Alert
        if (mTvLocalizationStatus != null) {
            mTvLocalizationStatus.setText(isEnglish ? "⚠️ LOST POSITION" : "⚠️ MẤT VỊ TRÍ");
        }

        // 6. Cruise Mode Badge & Labels
        if (mTvCruiseModeBadge != null) {
            mTvCruiseModeBadge.setText(isEnglish ? "Switch Mode" : "Đổi chế độ");
        }
        if (mTvCruiseHeaderTitle != null) {
            mTvCruiseHeaderTitle.setText(isEnglish ? "CRUISE PATROL" : "CHẾ ĐỘ Tuần Tra");
        }
        if (mBtnCruiseSelectAll != null) {
            mBtnCruiseSelectAll.setText(isEnglish ? "Select All" : "Chọn tất cả");
        }
        if (mBtnCruiseClearAll != null) {
            mBtnCruiseClearAll.setText(isEnglish ? "Clear" : "Bỏ chọn");
        }
        if (mBtnStartCruise != null) {
            mBtnStartCruise.setText(isEnglish ? "START CRUISE PATROL" : "BẮT ĐẦU Tuần Tra TUẦN TRA");
        }
        if (mTvCruiseActiveTitle != null) {
            mTvCruiseActiveTitle.setText(isEnglish ? "CRUISING PATROL ACTIVE" : "ĐANG Tuần Tra TUẦN TRA");
        }
        if (mBtnCruiseNext != null) {
            mBtnCruiseNext.setText(isEnglish ? "Next" : "Đi tiếp");
        }
        if (mBtnCruisePauseResume != null) {
            mBtnCruisePauseResume.setText(isEnglish ? "Pause" : "Tạm dừng");
        }
        if (mBtnCruiseFinish != null) {
            mBtnCruiseFinish.setText(isEnglish ? "Return Dock" : "Về trạm");
        }

        // Refresh Tray shelves status
        refreshTrayShelvesUi();

        if (speakGreeting) {
            if (isEnglish) {
                TTSPlayer.playEnglishText("Welcome to Le Hoang Robotics!", null);
                Toast.makeText(getContext(), "Switched to English", Toast.LENGTH_SHORT).show();
            } else {
                TTSPlayer.playVietnameseText("Lê Hoàng Robotics kính chào quý khách!", null);
                Toast.makeText(getContext(), "Đã chuyển sang Tiếng Việt", Toast.LENGTH_SHORT).show();
            }
        }
    }

    // =========================================================================
    // MULTI-FLOOR ELEVATOR MISSION RUNNER (KỊCH BẢN GIAO HÀNG ĐA TẦNG / THANG MÁY)
    // =========================================================================

    private String getFriendlyFloorLabel(String mapName) {
        if (TextUtils.isEmpty(mapName))
            return "Tầng 1";

        // 1. Kiểm tra cấu hình sàn/tầng chính xác từ floors_config.json của người dùng
        String configuredLabel = RobotMapManager.getFloorLabelFromConfig(mapName);
        if (!TextUtils.isEmpty(configuredLabel)) {
            return configuredLabel;
        }

        String lower = mapName.toLowerCase();
        String canon = RobotMapManager.canonicalize(mapName);

        // 2. Tầng G / Ground: bắt đầu bằng tg hoặc tangg hoặc chứa "tang g", "tầng g"
        // TUYỆT ĐỐI KHÔNG DÙNG canon.contains("g") vì chữ "tang" nào cũng có 'g'!
        if (canon.startsWith("tg") || canon.startsWith("tangg")
                || lower.contains("tang g") || lower.contains("tầng g") || lower.contains("ground")
                || lower.startsWith("g-") || lower.startsWith("tg-") || canon.equals("g")) {
            return "Tầng G";
        }

        // 3. Tầng 1
        if (canon.startsWith("t1") || canon.startsWith("tang1")
                || lower.contains("tang 1") || lower.contains("tầng 1") || lower.contains("mt1")
                || lower.startsWith("1-")) {
            return "Tầng 1";
        }

        // 4. Tầng 2
        if (canon.startsWith("t2") || canon.startsWith("tang2")
                || lower.contains("tang 2") || lower.contains("tầng 2") || lower.contains("mt2")
                || lower.startsWith("2-")) {
            return "Tầng 2";
        }

        // 5. Tầng 3
        if (canon.startsWith("t3") || canon.startsWith("tang3")
                || lower.contains("tang 3") || lower.contains("tầng 3") || lower.contains("mt3")
                || lower.startsWith("3-")) {
            return "Tầng 3";
        }

        // 6. Tầng 4
        if (canon.startsWith("t4") || canon.startsWith("tang4")
                || lower.contains("tang 4") || lower.contains("tầng 4") || lower.contains("mt4")
                || lower.startsWith("4-")) {
            return "Tầng 4";
        }

        return mapName;
    }

    private JsonObject findBestElevatorPoint(String mapName, boolean isCabin) {
        if (TextUtils.isEmpty(mapName))
            return null;
        try {
            JsonObject mapData = RobotMapManager.buildMapDataJson(mapName);
            JsonArray places = (mapData != null && mapData.has("places")) ? mapData.getAsJsonArray("places")
                    : new JsonArray();

            // Bổ sung các điểm lấy trực tiếp từ CoreService CHỈ KHI mapName là map đang
            // chạy
            String activeMap = mCurrentMap;
            if (TextUtils.isEmpty(activeMap))
                activeMap = RobotMapManager.getCurrentMapName();
            boolean isActiveMap = !TextUtils.isEmpty(activeMap)
                    && (RobotMapManager.canonicalize(activeMap).equals(RobotMapManager.canonicalize(mapName)) ||
                            RobotMapManager.normalizeMapName(activeMap)
                                    .equalsIgnoreCase(RobotMapManager.normalizeMapName(mapName)));
            if (isActiveMap && RobotApi.getInstance().isApiConnectedService()) {
                try {
                    List<com.ainirobot.coreservice.client.actionbean.Pose> livePlaces = RobotApi.getInstance()
                            .getPlaceList();
                    if (livePlaces != null && !livePlaces.isEmpty()) {
                        for (com.ainirobot.coreservice.client.actionbean.Pose lp : livePlaces) {
                            if (lp == null || TextUtils.isEmpty(lp.getName()))
                                continue;
                            boolean exists = false;
                            for (int i = 0; i < places.size(); i++) {
                                JsonObject ex = places.get(i).getAsJsonObject();
                                if (ex.has("name") && lp.getName().equalsIgnoreCase(ex.get("name").getAsString())) {
                                    exists = true;
                                    break;
                                }
                            }
                            if (!exists) {
                                JsonObject obj = new JsonObject();
                                obj.addProperty("name", lp.getName());
                                obj.addProperty("x", Math.round(lp.getX() * 100.0) / 100.0);
                                obj.addProperty("y", Math.round(lp.getY() * 100.0) / 100.0);
                                obj.addProperty("theta", Math.round(lp.getTheta() * 100.0) / 100.0);
                                places.add(obj);
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }

            if (places.size() > 0) {
                // 1. Exact priority matches
                String[] priorities = isCabin
                        ? new String[] { "TrongThangMay", "TrongThangMay_T2", "TrongThangMay_T1", "TrongThangMay_TG",
                                "TrongTM", "TrongTha", "Cabin" }
                        : new String[] { "ChoThangMay", "ChoThangMay_T2", "ChoThangMay_T1", "ChoThangMay_TG", "ChoTM",
                                "ChoThan", "SanhThangMay", "SanhCho" };

                for (String prio : priorities) {
                    for (int i = 0; i < places.size(); i++) {
                        JsonObject p = places.get(i).getAsJsonObject();
                        if (p.has("name") && prio.equalsIgnoreCase(p.get("name").getAsString().trim())) {
                            return p;
                        }
                    }
                }

                // 2. Canonical matching (removes diacritics, spaces, underscores)
                for (int i = 0; i < places.size(); i++) {
                    JsonObject p = places.get(i).getAsJsonObject();
                    if (p.has("name")) {
                        String cName = RobotMapManager.canonicalize(p.get("name").getAsString());
                        if (isCabin) {
                            if (cName.contains("trongthang") || cName.contains("cabin") || cName.contains("buongthang")
                                    || (cName.contains("trong") && cName.contains("thang")) || cName.contains("trongtm")
                                    || cName.contains("diemtrong")) {
                                return p;
                            }
                        } else {
                            if (cName.contains("chothang") || cName.contains("sanhthang")
                                    || (cName.contains("cho") && cName.contains("thang")) || cName.contains("chotm")
                                    || cName.contains("sanhcho") || cName.contains("diemcho")) {
                                return p;
                            }
                        }
                    }
                }
            }

            if (isCabin) {
                JsonObject universal = RobotMapManager.getUniversalCabinPoint();
                if (universal != null) {
                    Log.i(TAG, "findBestElevatorPoint: Fallback to universal cabin point for map '" + mapName + "': "
                            + universal);
                    return universal;
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "findBestElevatorPoint error: " + t.getMessage());
        }
        return null;
    }

    private String resolveCabinPoint(String mapName) {
        JsonObject p = findBestElevatorPoint(mapName, true);
        if (p != null && p.has("name"))
            return p.get("name").getAsString();
        JsonObject direct = RobotMapManager.getPlaceByName(mapName, "TrongThangMay");
        if (direct != null && direct.has("name"))
            return direct.get("name").getAsString();
        return "TrongThangMay";
    }

    private String resolveHallPoint(String mapName) {
        JsonObject p = findBestElevatorPoint(mapName, false);
        if (p != null && p.has("name"))
            return p.get("name").getAsString();
        JsonObject direct = RobotMapManager.getPlaceByName(mapName, "ChoThangMay");
        if (direct != null && direct.has("name"))
            return direct.get("name").getAsString();
        return "ChoThangMay";
    }

    private void updateElevatorConfigStatusUi() {
        if (mTvValElevatorConfig != null) {
            List<RobotMapManager.FloorItem> list = RobotMapManager.getFloorConfigs();
            mTvValElevatorConfig.setText(list.size() + " tầng ›");
        }
    }

    private void showElevatorConfigDialog() {
        if (getContext() == null)
            return;

        final List<RobotMapManager.FloorItem> currentFloors = new ArrayList<>(RobotMapManager.getFloorConfigs());
        final List<String> availableMaps = RobotMapManager.getAvailableMapList();

        final Dialog dialog = new Dialog(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.dialog_elevator_config);
        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int w = (int) (getResources().getDisplayMetrics().widthPixels * 0.90f);
            dialog.getWindow().setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT);
        }

        final LinearLayout containerFloors = dialog.findViewById(R.id.container_elevator_floors);
        final Button btnAddFloor = dialog.findViewById(R.id.btn_add_new_floor);
        final Button btnCancel = dialog.findViewById(R.id.btn_cancel_elevator_config);
        final Button btnSave = dialog.findViewById(R.id.btn_save_elevator_config);

        final Runnable[] refreshRowsRef = new Runnable[1];
        refreshRowsRef[0] = new Runnable() {
            @Override
            public void run() {
                containerFloors.removeAllViews();
                LayoutInflater inflater = LayoutInflater.from(getContext());

                if (currentFloors.isEmpty()) {
                    TextView tvEmpty = new TextView(getContext());
                    tvEmpty.setText("Chưa có tầng nào được cấu hình.\nBấm '+ THÊM TẦNG MỚI' bên dưới để thêm.");
                    tvEmpty.setTextColor(0xFF94A3B8);
                    tvEmpty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                    tvEmpty.setGravity(Gravity.CENTER);
                    tvEmpty.setPadding(0, dpToPx(20), 0, dpToPx(20));
                    containerFloors.addView(tvEmpty);
                    return;
                }

                for (int i = 0; i < currentFloors.size(); i++) {
                    final int index = i;
                    final RobotMapManager.FloorItem item = currentFloors.get(i);
                    View row = inflater.inflate(R.layout.item_elevator_floor_row, containerFloors, false);

                    TextView tvLabel = row.findViewById(R.id.tv_floor_label);
                    TextView tvMap = row.findViewById(R.id.tv_floor_map);
                    View btnChangeMap = row.findViewById(R.id.btn_change_map);
                    View btnDelete = row.findViewById(R.id.btn_delete_floor);

                    String labelText = !TextUtils.isEmpty(item.floorLabel) ? item.floorLabel
                            : ("Tầng " + item.floorNumber);
                    tvLabel.setText("🏢 " + labelText);
                    tvMap.setText("🗺️ Map: " + (!TextUtils.isEmpty(item.mapName) ? item.mapName : "(Chưa gán map)"));

                    btnChangeMap.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            if (availableMaps.isEmpty()) {
                                Toast.makeText(getContext(), "Không tìm thấy danh sách bản đồ!", Toast.LENGTH_SHORT)
                                        .show();
                                return;
                            }
                            CharSequence[] mapChoices = availableMaps.toArray(new CharSequence[0]);
                            new AlertDialog.Builder(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                                    .setTitle("🗺️ CHỌN BẢN ĐỒ CHO " + item.floorLabel.toUpperCase())
                                    .setItems(mapChoices, new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface d, int which) {
                                            item.mapName = availableMaps.get(which);
                                            refreshRowsRef[0].run();
                                        }
                                    })
                                    .setNegativeButton("Hủy", null)
                                    .show();
                        }
                    });

                    btnDelete.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            new AlertDialog.Builder(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                                    .setTitle("Xác nhận xóa tầng")
                                    .setMessage("Bạn có chắc muốn xóa " + item.floorLabel + " khỏi cấu hình thang máy?")
                                    .setPositiveButton("Xóa", new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface d, int which) {
                                            currentFloors.remove(index);
                                            refreshRowsRef[0].run();
                                        }
                                    })
                                    .setNegativeButton("Hủy", null)
                                    .show();
                        }
                    });

                    containerFloors.addView(row);
                }
            }
        };

        refreshRowsRef[0].run();

        // Thêm tầng mới: danh sách preset phong phú
        btnAddFloor.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String[] floorPresets = new String[] {
                        "Tầng G", "Tầng 1", "Tầng 2", "Tầng 3", "Tầng 4",
                        "Tầng 5", "Tầng 6", "Tầng 7", "Tầng 8", "Tầng B1", "Tầng B2"
                };

                new AlertDialog.Builder(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                        .setTitle("➕ CHỌN TẦNG CẦN THÊM")
                        .setItems(floorPresets, new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int which) {
                                final String selectedFloorName = floorPresets[which];
                                if (availableMaps.isEmpty()) {
                                    RobotMapManager.FloorItem newItem = new RobotMapManager.FloorItem(
                                            selectedFloorName.replaceAll("[^0-9]", ""),
                                            selectedFloorName,
                                            "",
                                            "TrongThangMay",
                                            "ChoThangMay");
                                    currentFloors.add(newItem);
                                    refreshRowsRef[0].run();
                                    return;
                                }

                                CharSequence[] mapChoices = availableMaps.toArray(new CharSequence[0]);
                                new AlertDialog.Builder(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                                        .setTitle("🗺️ CHỌN BẢN ĐỒ GẮN CHO " + selectedFloorName.toUpperCase())
                                        .setItems(mapChoices, new DialogInterface.OnClickListener() {
                                            @Override
                                            public void onClick(DialogInterface d2, int mapIdx) {
                                                String chosenMap = availableMaps.get(mapIdx);
                                                String numOnly = selectedFloorName.replaceAll("[^0-9]", "");
                                                if (TextUtils.isEmpty(numOnly))
                                                    numOnly = selectedFloorName;
                                                RobotMapManager.FloorItem newItem = new RobotMapManager.FloorItem(
                                                        numOnly,
                                                        selectedFloorName,
                                                        chosenMap,
                                                        "TrongThangMay",
                                                        "ChoThangMay");
                                                currentFloors.add(newItem);
                                                refreshRowsRef[0].run();
                                            }
                                        })
                                        .setNegativeButton("Hủy", null)
                                        .show();
                            }
                        })
                        .setNegativeButton("Hủy", null)
                        .show();
            }
        });

        btnCancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });

        btnSave.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean saved = RobotMapManager.saveFloorConfigs(currentFloors);
                if (saved) {
                    Toast.makeText(getContext(), "✅ Đã lưu cấu hình thang máy (" + currentFloors.size() + " tầng)!",
                            Toast.LENGTH_LONG).show();
                    refreshFloorTabsUi();
                    loadStationsFromMap();
                    updateElevatorConfigStatusUi();
                    dialog.dismiss();
                } else {
                    Toast.makeText(getContext(), "❌ Lưu cấu hình thất bại, vui lòng thử lại!", Toast.LENGTH_SHORT)
                            .show();
                }
            }
        });

        dialog.show();
    }

    private void showMultiFloorMissionSetupDialog() {
        if (getContext() == null)
            return;

        // Synchronize fresh active map
        String current = mCurrentMap;
        if (TextUtils.isEmpty(current) && GlobalData.getInstance() != null) {
            current = GlobalData.getInstance().getCurrentMapName();
        }
        if (TextUtils.isEmpty(current)) {
            current = RobotMapManager.getCurrentMapName();
        }

        // ƯU TIÊN: Lấy đúng danh sách tầng đã cấu hình trong Thang máy
        // (floors_config.json)
        // để robot chỉ hiển thị các tầng và map thực tế đang sử dụng (vd: Tầng G, Tầng
        // 2)
        List<RobotMapManager.FloorItem> configuredFloors = RobotMapManager.getFloorConfigs();
        final List<String> sourceOptions = new ArrayList<>();
        final List<String> sourceMapKeys = new ArrayList<>();

        if (configuredFloors != null && !configuredFloors.isEmpty()) {
            for (RobotMapManager.FloorItem fi : configuredFloors) {
                String m = fi.mapName;
                if (TextUtils.isEmpty(m) || m.toLowerCase().contains("timeout"))
                    continue;
                String label = !TextUtils.isEmpty(fi.floorLabel) ? fi.floorLabel : ("Tầng " + fi.floorNumber);
                boolean isCur = m.equalsIgnoreCase(current)
                        || RobotMapManager.canonicalize(m).equals(RobotMapManager.canonicalize(current));
                sourceOptions.add((isCur ? "📍 [HIỆN TẠI] " : "🏢 ") + label + " (" + m + ")");
                sourceMapKeys.add(m);
            }
        }

        // Dự phòng nếu chưa có cấu hình tầng nào: lấy các map hợp lệ từ RobotMapManager
        if (sourceMapKeys.isEmpty()) {
            final List<String> availableMaps = RobotMapManager.getAvailableMapList();
            for (String m : availableMaps) {
                if (m.toLowerCase().contains("timeout"))
                    continue;
                boolean isCur = m.equalsIgnoreCase(current)
                        || RobotMapManager.canonicalize(m).equals(RobotMapManager.canonicalize(current));
                sourceOptions.add((isCur ? "📍 [HIỆN TẠI] " : "🏢 ") + getFriendlyFloorLabel(m) + " (" + m + ")");
                sourceMapKeys.add(m);
            }
        }

        if (sourceMapKeys.isEmpty()) {
            Toast.makeText(getContext(), "Không tìm thấy danh sách bản đồ hợp lệ!", Toast.LENGTH_SHORT).show();
            return;
        }

        final CharSequence[] sourceItems = sourceOptions.toArray(new CharSequence[0]);
        new AlertDialog.Builder(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("📍 BƯỚC 1: XÁC NHẬN TẦNG XUẤT PHÁT CỦA ROBOT")
                .setItems(sourceItems, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        final String selectedSourceMap = sourceMapKeys.get(which);
                        onSourceFloorSelectedForMission(selectedSourceMap, sourceMapKeys);
                    }
                })
                .setNegativeButton("Hủy", null)
                .show();
    }

    private void onSourceFloorSelectedForMission(final String sourceMap, final List<String> availableMaps) {
        if (getContext() == null)
            return;

        final List<String> targetFloorOptions = new ArrayList<>();
        final List<String> targetMapKeys = new ArrayList<>();
        for (String m : availableMaps) {
            if (!m.equalsIgnoreCase(sourceMap) && !m.toLowerCase().contains("timeout")) {
                targetFloorOptions.add("🏢 " + getFriendlyFloorLabel(m) + " (" + m + ")");
                targetMapKeys.add(m);
            }
        }

        if (targetMapKeys.isEmpty()) {
            for (String m : availableMaps) {
                if (!m.toLowerCase().contains("timeout")) {
                    targetFloorOptions.add("🏢 " + getFriendlyFloorLabel(m) + " (" + m + ")");
                    targetMapKeys.add(m);
                }
            }
        }

        final CharSequence[] floorItems = targetFloorOptions.toArray(new CharSequence[0]);
        new AlertDialog.Builder(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("🚀 BƯỚC 2: CHỌN TẦNG ĐÍCH ĐẾN CẦN GIAO HÀNG")
                .setItems(floorItems, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        final String targetMap = targetMapKeys.get(which);
                        onTargetFloorSelectedForMission(sourceMap, targetMap);
                    }
                })
                .setNegativeButton("Quay lại", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        showMultiFloorMissionSetupDialog();
                    }
                })
                .show();
    }

    private void onTargetFloorSelectedForMission(final String sourceMap, final String targetMap) {
        if (getContext() == null)
            return;

        // Query places on target map
        JsonObject targetMapData = RobotMapManager.buildMapDataJson(targetMap);
        JsonArray places = targetMapData != null && targetMapData.has("places") ? targetMapData.getAsJsonArray("places")
                : new JsonArray();
        final List<String> targetTables = new ArrayList<>();

        for (int i = 0; i < places.size(); i++) {
            JsonObject obj = places.get(i).getAsJsonObject();
            String name = obj.has("name") ? obj.get("name").getAsString() : "";
            if (TextUtils.isEmpty(name))
                continue;
            String lower = name.toLowerCase();
            if (!lower.contains("thang") && !lower.contains("cabin") && !lower.contains("charg")
                    && !lower.contains("stand") && !lower.contains("sạc") && !lower.contains("chờ")
                    && !lower.contains("position")) {
                targetTables.add(name);
            }
        }

        if (targetTables.isEmpty()) {
            for (int i = 0; i < places.size(); i++) {
                JsonObject obj = places.get(i).getAsJsonObject();
                String name = obj.has("name") ? obj.get("name").getAsString() : "";
                if (!TextUtils.isEmpty(name) && !name.toLowerCase().contains("thang")
                        && !name.toLowerCase().contains("cabin")) {
                    targetTables.add(name);
                }
            }
        }

        // Tự động gợi ý bàn chuẩn theo tầng nếu bản đồ tầng đích chưa định nghĩa tên
        // bàn
        if (targetTables.isEmpty()) {
            String floorLabel = getFriendlyFloorLabel(targetMap);
            String cFloor = RobotMapManager.canonicalize(targetMap);
            if (cFloor.contains("g") || floorLabel.contains("G")) {
                targetTables.add("Ban1G");
                targetTables.add("Ban2G");
                targetTables.add("Ban3G");
            } else if (cFloor.contains("1") || floorLabel.contains("1")) {
                targetTables.add("Ban1-1");
                targetTables.add("Ban1-2");
                targetTables.add("Ban1-3");
            } else {
                targetTables.add("Ban2-1");
                targetTables.add("Ban2-2");
                targetTables.add("Ban2-3");
            }
        }

        final CharSequence[] tableItems = new CharSequence[targetTables.size()];
        for (int i = 0; i < targetTables.size(); i++) {
            tableItems[i] = "🍽️ " + targetTables.get(i);
        }

        new AlertDialog.Builder(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("🍽️ CHỌN BÀN GIAO MÓN TẠI " + getFriendlyFloorLabel(targetMap) + ":")
                .setItems(tableItems, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String targetStation = targetTables.get(which);
                        confirmAndLaunchMultiFloorMission(sourceMap, targetMap, targetStation);
                    }
                })
                .setNegativeButton("Quay lại", null)
                .show();
    }

    private void confirmAndLaunchMultiFloorMission(final String sourceMap, final String targetMap,
            final String targetStation) {
        if (getContext() == null)
            return;

        final String sourceHall = resolveHallPoint(sourceMap);
        JsonObject pSourceHall = RobotMapManager.getPlaceByName(sourceMap, sourceHall);
        if (pSourceHall == null)
            pSourceHall = findBestElevatorPoint(sourceMap, false);
        String actualSourceHall = (pSourceHall != null && pSourceHall.has("name"))
                ? pSourceHall.get("name").getAsString()
                : sourceHall;
        String sourceHallCoord = (pSourceHall != null && pSourceHall.has("x"))
                ? String.format(Locale.US, " (X=%.2fm, Y=%.2fm)", pSourceHall.get("x").getAsFloat(),
                        pSourceHall.get("y").getAsFloat())
                : " ⚠️ [CHƯA CÓ TỌA ĐỘ TRÊN BẢN ĐỒ]";

        final String cabinPoint = resolveCabinPoint(sourceMap);
        JsonObject pCabin = RobotMapManager.getPlaceByName(sourceMap, cabinPoint);
        if (pCabin == null)
            pCabin = findBestElevatorPoint(sourceMap, true);
        String actualCabin = (pCabin != null && pCabin.has("name")) ? pCabin.get("name").getAsString() : cabinPoint;
        String cabinCoord = (pCabin != null && pCabin.has("x"))
                ? String.format(Locale.US, " (X=%.2fm, Y=%.2fm)", pCabin.get("x").getAsFloat(),
                        pCabin.get("y").getAsFloat())
                : " ⚠️ [CHƯA CÓ TỌA ĐỘ TRÊN BẢN ĐỒ]";

        final String targetHall = resolveHallPoint(targetMap);
        JsonObject pTargetHall = RobotMapManager.getPlaceByName(targetMap, targetHall);
        if (pTargetHall == null)
            pTargetHall = findBestElevatorPoint(targetMap, false);
        String actualTargetHall = (pTargetHall != null && pTargetHall.has("name"))
                ? pTargetHall.get("name").getAsString()
                : targetHall;
        String targetHallCoord = (pTargetHall != null && pTargetHall.has("x"))
                ? String.format(Locale.US, " (X=%.2fm, Y=%.2fm)", pTargetHall.get("x").getAsFloat(),
                        pTargetHall.get("y").getAsFloat())
                : " ⚠️ [CHƯA CÓ TỌA ĐỘ TRÊN BẢN ĐỒ]";

        StringBuilder warnings = new StringBuilder();
        if (pSourceHall == null) {
            warnings.append("\n⚠️ CHÚ Ý: Chưa tìm thấy tọa độ điểm chờ '").append(actualSourceHall)
                    .append("' trên map xuất phát!");
        }
        if (pCabin == null) {
            warnings.append("\n⚠️ CHÚ Ý: Chưa tìm thấy tọa độ cabin '").append(actualCabin).append("'!");
        }
        if (pTargetHall == null) {
            warnings.append("\n⚠️ CHÚ Ý: Chưa tìm thấy tọa độ điểm ra sảnh '").append(actualTargetHall)
                    .append("' trên map đích!");
        }

        String msg = "LỘ TRÌNH THỬ NGHIỆM ĐI THANG MÁY:\n\n"
                + "📍 Tầng xuất phát: " + getFriendlyFloorLabel(sourceMap) + " ('" + sourceMap + "')\n"
                + "   • Điểm chờ sảnh: " + actualSourceHall + sourceHallCoord + "\n"
                + "   • Điểm vào cabin: " + actualCabin + cabinCoord + "\n\n"
                + "🎯 Tầng đích: " + getFriendlyFloorLabel(targetMap) + " ('" + targetMap + "')\n"
                + "   • Neo vị trí cabin: " + actualCabin + " (Khóa tức thì tại buồng thang)\n"
                + "   • Điểm ra sảnh: " + actualTargetHall + targetHallCoord + "\n"
                + "   • Bàn giao món: " + targetStation + "\n"
                + (warnings.length() > 0 ? warnings.toString() + "\n"
                        : "\n✅ Tất cả tọa độ các điểm chờ và cabin đã sẵn sàng!\n")
                + "\nRobot sẽ tự động di chuyển chính xác theo tọa độ tới từng điểm và hướng dẫn từng bước trên màn hình.";

        final String finalSourceHall = actualSourceHall;
        final String finalCabinPoint = actualCabin;
        final String finalTargetHall = actualTargetHall;

        new AlertDialog.Builder(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                .setTitle("🚀 XÁC NHẬN KỊCH BẢN LIÊN TẦNG")
                .setMessage(msg)
                .setPositiveButton("🚀 BẮT ĐẦU CHẠY", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        startMultiFloorMission(sourceMap, targetMap, targetStation, finalSourceHall, finalCabinPoint,
                                finalTargetHall);
                    }
                })
                .setNegativeButton("Hủy", null)
                .show();
    }

    private void startMultiFloorMission(final String sourceMap, final String targetMap, final String targetStation,
            final String sourceHall, final String cabinPoint, final String targetHall) {
        if (getContext() == null)
            return;

        if (RobotApi.getInstance().isApiConnectedService() && !RobotApi.getInstance().isRobotEstimate()) {
            Toast.makeText(getContext(),
                    "⚠️ Robot đang mất định vị! Vui lòng định vị lại robot trước khi bắt đầu nhiệm vụ liên tầng.",
                    Toast.LENGTH_LONG).show();
            TTSPlayer.playVietnameseText(
                    "Robot đang mất định vị. Vui lòng định vị lại robot trước khi thực hiện nhiệm vụ liên tầng.", null);
            return;
        }

        mMissionSourceMap = sourceMap;
        mMissionTargetMap = targetMap;
        mMissionTargetStation = targetStation;
        mMissionSourceHallStation = sourceHall;
        mMissionCabinStation = cabinPoint;
        mMissionTargetHallStation = targetHall;

        if (mElevatorMissionDialog != null && mElevatorMissionDialog.isShowing()) {
            try {
                mElevatorMissionDialog.dismiss();
            } catch (Throwable ignored) {
            }
        }

        mElevatorMissionDialog = new Dialog(getContext(), AlertDialog.THEME_DEVICE_DEFAULT_DARK);
        mElevatorMissionDialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        mElevatorMissionDialog.setContentView(R.layout.dialog_multi_floor_mission);
        mElevatorMissionDialog.setCancelable(false);
        if (mElevatorMissionDialog.getWindow() != null) {
            mElevatorMissionDialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        }

        // Bind dialog views
        mMissionTvRoute = mElevatorMissionDialog.findViewById(R.id.tv_mission_route);
        mMissionTvStepBadge = mElevatorMissionDialog.findViewById(R.id.tv_mission_step_badge);
        mMissionTvStatusTitle = mElevatorMissionDialog.findViewById(R.id.tv_mission_status_title);
        mMissionTvStatusDetail = mElevatorMissionDialog.findViewById(R.id.tv_mission_status_detail);
        mMissionTvStep1 = mElevatorMissionDialog.findViewById(R.id.tv_step_1_pill);
        mMissionTvStep2 = mElevatorMissionDialog.findViewById(R.id.tv_step_2_pill);
        mMissionTvStep3 = mElevatorMissionDialog.findViewById(R.id.tv_step_3_pill);
        mMissionTvStep4 = mElevatorMissionDialog.findViewById(R.id.tv_step_4_pill);
        mMissionTvStep5 = mElevatorMissionDialog.findViewById(R.id.tv_step_5_pill);
        mMissionBtnAction = mElevatorMissionDialog.findViewById(R.id.btn_mission_action);
        mMissionBtnSkip = mElevatorMissionDialog.findViewById(R.id.btn_mission_skip);
        mMissionBtnAbort = mElevatorMissionDialog.findViewById(R.id.btn_mission_abort);

        if (mMissionTvRoute != null) {
            mMissionTvRoute.setText("Lộ trình: " + getFriendlyFloorLabel(sourceMap) + " ➔ "
                    + getFriendlyFloorLabel(targetMap) + " (Bàn " + targetStation + ")");
        }

        if (mMissionBtnAction != null) {
            mMissionBtnAction.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    onMissionActionButtonClicked();
                }
            });
        }

        if (mMissionBtnSkip != null) {
            mMissionBtnSkip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    onMissionSkipButtonClicked();
                }
            });
        }

        if (mMissionBtnAbort != null) {
            mMissionBtnAbort.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    abortElevatorMission();
                }
            });
        }

        mElevatorMissionDialog.show();

        // Start Step 1
        mElevatorMissionStep = ElevatorMissionStep.STEP_1_GOING_TO_HALL;
        updateMissionStepUI(1,
                "Robot đang di chuyển đến sảnh chờ: '" + sourceHall + "'...",
                "Vui lòng quan sát robot di chuyển ra vị trí sảnh thang máy.",
                false,
                "ĐANG DI CHUYỂN RA SẢNH...");

        TTSPlayer.playVietnameseText("Robot bắt đầu nhiệm vụ liên tầng. Đang di chuyển đến sảnh chờ thang máy.", null);
        Log.i(TAG, "MultiFloorMission: Step 1 navigating to " + sourceHall);

        navigateToElevatorPoint(sourceMap, sourceHall, new Runnable() {
            @Override
            public void run() {
                mElevatorMissionStep = ElevatorMissionStep.STEP_1_ARRIVED_HALL;
                updateMissionStepUI(1,
                        "Đã tới sảnh chờ thang máy!",
                        "Mở cửa buồng thang máy và bấm nút bên dưới để robot tiến vào cabin.",
                        true,
                        "🛗 CỬA THANG ĐÃ MỞ ➔ CHO ROBOT VÀO CABIN");
                TTSPlayer.playVietnameseText(
                        "Đã tới sảnh chờ thang máy. Vui lòng mở cửa buồng thang và cho robot vào trong.", null);
                startAutoElevatorMqttIfAvailable();
            }
        });
    }

    private String resolveFloorIdForMap(String mapName) {
        if (TextUtils.isEmpty(mapName)) return "1";
        try {
            java.util.List<RobotMapManager.FloorItem> floors = RobotMapManager.getFloorConfigs();
            if (floors != null) {
                for (RobotMapManager.FloorItem f : floors) {
                    if (f != null && mapName.equalsIgnoreCase(f.mapName)) {
                        return !TextUtils.isEmpty(f.floorNumber) ? f.floorNumber : "1";
                    }
                }
            }
        } catch (Throwable ignored) {}
        String low = mapName.toLowerCase(Locale.ROOT);
        if (low.contains("tangg") || low.contains("tang_g") || low.contains("tang g")) return "G";
        String digits = mapName.replaceAll("^.*?(\\d+).*$", "$1");
        return !TextUtils.isEmpty(digits) ? digits : "1";
    }

    private void startAutoElevatorMqttIfAvailable() {
        final com.ainirobot.robotos.cloud.ElevatorMqttManager mqtt = com.ainirobot.robotos.cloud.ElevatorMqttManager.getInstance();
        if (!mqtt.isConfigured() || !mqtt.isSynced()) return;

        final String pickupFloor = resolveFloorIdForMap(mMissionSourceMap);
        final String destFloor = resolveFloorIdForMap(mMissionTargetMap);
        mqtt.setListener(new com.ainirobot.robotos.cloud.ElevatorMqttManager.ElevatorEventListener() {
            @Override
            public void onStateUpdated(String currentFloor, String doorState, boolean carStopped, String controllerStatus) {}

            @Override
            public void onTripProgress(String phase, String stage, String targetFloor, String grantId, String reason) {
                if ("PICKUP".equals(phase) && "ENTERING".equals(stage) && mElevatorMissionStep == ElevatorMissionStep.STEP_1_ARRIVED_HALL) {
                    if (mqtt.isDoorGrantValidForPhase(pickupFloor)) {
                        onMissionActionButtonClicked();
                    }
                } else if ("DROPOFF".equals(phase) && "EXITING".equals(stage) && mElevatorMissionStep == ElevatorMissionStep.STEP_3_SWITCHING_MAP_AND_RELOCALIZING) {
                    if (mqtt.isDoorGrantValidForPhase(destFloor)) {
                        onMissionActionButtonClicked();
                    }
                }
            }

            @Override
            public void onCanEnterCabin(String floor, String grantId) {
                if (mElevatorMissionStep == ElevatorMissionStep.STEP_1_ARRIVED_HALL && mqtt.isDoorGrantValidForPhase(floor)) {
                    mqtt.requestEntering();
                }
            }

            @Override
            public void onCanExitCabin(String floor, String grantId) {
                if (mElevatorMissionStep == ElevatorMissionStep.STEP_2_IN_CABIN) {
                    onMissionActionButtonClicked();
                }
            }

            @Override
            public void onTripCompleted() {
                Log.i(TAG, "Elevator MQTT v1 trip COMPLETED");
            }

            @Override
            public void onTripAborted(String stage, String reason) {
                Log.w(TAG, "Elevator MQTT v1 trip aborted: " + stage + " / " + reason);
                Toast.makeText(getContext(), "⚠️ Thang máy hủy lượt (" + reason + ")", Toast.LENGTH_LONG).show();
            }
        });
        mqtt.callElevator(pickupFloor, destFloor);
        Toast.makeText(getContext(), "🛗 Đã gọi thang máy tự động qua MQTT (" + pickupFloor + " → " + destFloor + ")", Toast.LENGTH_SHORT).show();
    }

    private void onMissionActionButtonClicked() {
        if (mElevatorMissionStep == ElevatorMissionStep.STEP_1_ARRIVED_HALL) {
            // Advance to Step 2: Enter Cabin
            mElevatorMissionStep = ElevatorMissionStep.STEP_2_ENTERING_CABIN;
            updateMissionStepUI(2,
                    "Robot đang tiến vào trong buồng thang máy: '" + mMissionCabinStation + "'...",
                    "Vui lòng giữ cửa thang mở để robot đi vào an toàn.",
                    false,
                    "ĐANG TIẾN VÀO BUỒNG CABIN...");

            TTSPlayer.playVietnameseText("Cửa thang máy đã mở. Robot đang tiến vào trong buồng thang máy.", null);
            Log.i(TAG, "MultiFloorMission: Step 2 navigating to " + mMissionCabinStation);

            navigateToElevatorPoint(mMissionSourceMap, mMissionCabinStation, new Runnable() {
                @Override
                public void run() {
                    mElevatorMissionStep = ElevatorMissionStep.STEP_2_IN_CABIN;
                    String targetFloor = getFriendlyFloorLabel(mMissionTargetMap);
                    updateMissionStepUI(2,
                            "Robot đã vào trong buồng cabin an toàn!",
                            "Hãy bấm chọn " + targetFloor
                                    + " trên bảng điều khiển thang máy. Khi thang tới tầng, bấm nút bên dưới.",
                            true,
                            "🏢 THANG ĐÃ ĐẾN " + targetFloor + " ➔ ĐỔI MAP & ĐỊNH VỊ");
                    TTSPlayer
                            .playVietnameseText("Robot đã an toàn trong buồng thang máy. Vui lòng điều khiển thang lên "
                                    + targetFloor + ".", null);
                    com.ainirobot.robotos.cloud.ElevatorMqttManager.getInstance().confirmEntered();
                }
            });
        } else if (mElevatorMissionStep == ElevatorMissionStep.STEP_2_IN_CABIN) {
            // Advance to Step 3: Switch Map & Instant Relocalize
            mElevatorMissionStep = ElevatorMissionStep.STEP_3_SWITCHING_MAP_AND_RELOCALIZING;
            final String targetFloor = getFriendlyFloorLabel(mMissionTargetMap);
            updateMissionStepUI(3,
                    "Đang đổi sang bản đồ '" + mMissionTargetMap + "'...",
                    "Hệ thống đang nạp bản đồ tầng đích và neo vị trí tức thì (ForceEstimate).",
                    false,
                    "ĐANG ĐỔI BẢN ĐỒ & KHÓA VỊ TRÍ...");

            TTSPlayer.playVietnameseText(
                    "Thang máy đã đến " + targetFloor + ". Đang đổi bản đồ và tự động định vị lại.", null);
            Log.i(TAG, "MultiFloorMission: Step 3 switching map to " + mMissionTargetMap);

            RobotMapManager.switchMap(mMissionTargetMap, new CommandListener() {
                @Override
                public void onResult(int result, String message) {
                    mHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            mCurrentMap = mMissionTargetMap;
                            checkAndSyncCurrentMap(true);

                            // Find TrongThangMay on target map
                            JsonObject p = findBestElevatorPoint(mMissionTargetMap, true);
                            if (p == null) {
                                p = RobotMapManager.getPlaceByName(mMissionTargetMap, mMissionCabinStation);
                            }
                            if (p == null) {
                                p = RobotMapManager.getPlaceByName(mMissionTargetMap, "TrongThangMay");
                            }
                            if (p == null) {
                                p = RobotMapManager.getPlaceByName(mMissionTargetMap, "TrongThangMay_T2");
                            }
                            if (p == null) {
                                p = RobotMapManager.getPlaceByName(mMissionTargetMap, "TrongThangMay_T1");
                            }
                            if (p == null) {
                                p = RobotMapManager.getPlaceByName(mMissionTargetMap, "TrongThangMay_TG");
                            }
                            if (p != null) {
                                float x = p.get("x").getAsFloat();
                                float y = p.get("y").getAsFloat();
                                float theta = p.has("theta") ? p.get("theta").getAsFloat() : 0.0f;
                                String cabinLabel = p.has("name") ? p.get("name").getAsString() : "TrongThangMay";

                                if (RobotPosePersistenceManager.getInstance() != null) {
                                    RobotPosePersistenceManager.getInstance().applyPoseEstimate(x, y, theta, cabinLabel,
                                            new RobotPosePersistenceManager.RelocalizeCallback() {
                                                @Override
                                                public void onResult(final boolean success, final String msg) {
                                                    mHandler.post(new Runnable() {
                                                        @Override
                                                        public void run() {
                                                            updateLocalizationBadge(true);
                                                            updateMissionStepUI(3,
                                                                    "Đã đổi sang " + targetFloor
                                                                            + " & Khóa vị trí tức thì!",
                                                                    "Cửa thang máy tầng đích đã mở, bấm nút bên dưới để robot bước ra sảnh.",
                                                                    true,
                                                                    "🚪 CỬA TẦNG ĐÍCH ĐÃ MỞ ➔ CHO ROBOT RA SẢNH");
                                                            TTSPlayer.playVietnameseText("Đã đổi sang " + targetFloor
                                                                    + " và định vị tức thì thành công. Cửa thang mở, vui lòng cho robot ra ngoài sảnh.",
                                                                    null);
                                                            com.ainirobot.robotos.cloud.ElevatorMqttManager.getInstance().requestExiting();
                                                        }
                                                    });
                                                }
                                            });
                                    return;
                                }
                            }

                            // Fallback if no cabin coords found
                            updateLocalizationBadge(true);
                            updateMissionStepUI(3,
                                    "Đã đổi sang " + targetFloor + "!",
                                    "Cửa thang máy tầng đích đã mở, bấm nút bên dưới để robot bước ra sảnh.",
                                    true,
                                    "🚪 CỬA TẦNG ĐÍCH ĐÃ MỞ ➔ CHO ROBOT RA SẢNH");
                            TTSPlayer.playVietnameseText(
                                    "Đã đổi sang " + targetFloor + ". Cửa thang mở, vui lòng cho robot ra ngoài sảnh.",
                                    null);
                        }
                    }, 1200);
                }
            });
        } else if (mElevatorMissionStep == ElevatorMissionStep.STEP_3_SWITCHING_MAP_AND_RELOCALIZING) {
            // Lượt đi: Robot lăn bánh ra ngoài sảnh VÀ TỰ ĐỘNG TIẾP TỤC ĐẾN BÀN GIAO MÓN!
            mElevatorMissionStep = ElevatorMissionStep.STEP_4_EXITING_AND_GOING_TO_TABLE;
            updateMissionStepUI(4,
                    "Robot đang lăn bánh ra ngoài sảnh: '" + mMissionTargetHallStation + "'...",
                    "Vui lòng quan sát robot ra khỏi cabin thang máy an toàn. Robot sẽ tự động tiếp tục đến bàn.",
                    false,
                    "ĐANG LĂN BÁNH RA NGOÀI SẢNH...");

            TTSPlayer.playVietnameseText(
                    "Cửa thang máy đã mở. Robot đang lăn bánh ra ngoài sảnh và tự động đi đến bàn giao món.", null);
            Log.i(TAG, "MultiFloorMission: Step 4 navigating to hall " + mMissionTargetHallStation);

            navigateToElevatorPoint(mMissionTargetMap, mMissionTargetHallStation, new Runnable() {
                @Override
                public void run() {
                    // KHI RA TỚI SẢNH: TỰ ĐỘNG ĐI GIAO MÓN LUÔN (BỎ BƯỚC BẤM NÚT DỪNG)!
                    com.ainirobot.robotos.cloud.ElevatorMqttManager.getInstance().confirmExited();
                    updateMissionStepUI(4,
                            "Đã ra sảnh an toàn ➔ Đang tự động đến bàn: '" + mMissionTargetStation + "'...",
                            "Robot đang tự động di chuyển đến bàn để giao món.",
                            false,
                            "ĐANG TỰ ĐỘNG DI CHUYỂN TỚI BÀN...");

                    TTSPlayer.playVietnameseText("Robot đã ra ngoài sảnh an toàn. Đang tự động di chuyển đến bàn "
                            + mMissionTargetStation + " để giao món.", null);
                    Log.i(TAG, "MultiFloorMission: Auto-navigating from hall to target table " + mMissionTargetStation);

                    navigateToElevatorPoint(mMissionTargetMap, mMissionTargetStation, new Runnable() {
                        @Override
                        public void run() {
                            mElevatorMissionStep = ElevatorMissionStep.STEP_4_DELIVERING_AT_TABLE;
                            String sourceFloor = getFriendlyFloorLabel(mMissionSourceMap);
                            updateMissionStepUI(4,
                                    "🎉 ĐÃ TỚI BÀN '" + mMissionTargetStation + "' - KÍNH MỜI NHẬN MÓN!",
                                    "Kính mời quý khách nhận món trên khay. Sau khi lấy món, bấm nút bên dưới để robot tự động về điểm chờ "
                                            + sourceFloor + ".",
                                    true,
                                    "✅ ĐÃ LẤY MÓN ➔ VỀ LẠI " + sourceFloor.toUpperCase());
                            TTSPlayer.playVietnameseText("Xin chào quý khách, món ăn đã được giao tới bàn "
                                    + mMissionTargetStation + ". Kính mời quý khách nhận món!", null);
                        }
                    });
                }
            });
        } else if (mElevatorMissionStep == ElevatorMissionStep.STEP_4_DELIVERING_AT_TABLE) {
            // Khách lấy món xong -> Dọn dẹp khay và tự động bắt đầu nhiệm vụ đi thang máy
            // chiều về!
            for (TraySlot slot : mTraySlots) {
                slot.destination = "";
                slot.targetMap = "";
                slot.targetFloorLabel = "";
            }
            mActiveTray = 1;
            refreshTrayShelvesUi();
            startReturnTripFromTable();
        } else if (mElevatorMissionStep == ElevatorMissionStep.STEP_RETURN_ARRIVED_HALL) {
            // Lượt về: Robot tiến vào buồng cabin
            mElevatorMissionStep = ElevatorMissionStep.STEP_RETURN_ENTERING_CABIN;
            updateMissionStepUI(5,
                    "Robot đang tiến vào trong buồng thang máy: '" + mMissionCabinStation + "'...",
                    "Vui lòng giữ cửa thang mở để robot đi vào an toàn.",
                    false,
                    "ĐANG TIẾN VÀO BUỒNG CABIN...");

            TTSPlayer.playVietnameseText("Cửa thang máy đã mở. Robot đang tiến vào trong buồng thang máy.", null);
            Log.i(TAG, "MultiFloorMission Return: Entering cabin " + mMissionCabinStation);

            navigateToElevatorPoint(mMissionTargetMap, mMissionCabinStation, new Runnable() {
                @Override
                public void run() {
                    mElevatorMissionStep = ElevatorMissionStep.STEP_RETURN_IN_CABIN;
                    String sourceFloor = getFriendlyFloorLabel(mMissionSourceMap);
                    updateMissionStepUI(5,
                            "Robot đã vào trong buồng cabin an toàn!",
                            "Hãy bấm chọn " + sourceFloor
                                    + " trên bảng điều khiển thang máy. Khi thang tới tầng, bấm nút bên dưới.",
                            true,
                            "🏢 THANG ĐÃ VỀ " + sourceFloor.toUpperCase() + " ➔ ĐỔI MAP & ĐỊNH VỊ");
                    TTSPlayer.playVietnameseText(
                            "Robot đã an toàn trong buồng thang máy. Vui lòng điều khiển thang về " + sourceFloor + ".",
                            null);
                }
            });
        } else if (mElevatorMissionStep == ElevatorMissionStep.STEP_RETURN_IN_CABIN) {
            // Lượt về: Đổi Map về tầng xuất phát & Khóa vị trí tức thì
            mElevatorMissionStep = ElevatorMissionStep.STEP_RETURN_SWITCHING_MAP_AND_RELOCALIZING;
            final String sourceFloor = getFriendlyFloorLabel(mMissionSourceMap);
            updateMissionStepUI(5,
                    "Đang đổi sang bản đồ '" + mMissionSourceMap + "'...",
                    "Hệ thống đang nạp bản đồ tầng xuất phát và neo vị trí tức thì (ForceEstimate).",
                    false,
                    "ĐANG ĐỔI BẢN ĐỒ & KHÓA VỊ TRÍ...");

            TTSPlayer.playVietnameseText("Thang máy đã về " + sourceFloor + ". Đang đổi bản đồ và tự động định vị lại.",
                    null);
            Log.i(TAG, "MultiFloorMission Return: Switching map to " + mMissionSourceMap);

            RobotMapManager.switchMap(mMissionSourceMap, new CommandListener() {
                @Override
                public void onResult(int result, String message) {
                    mHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            mCurrentMap = mMissionSourceMap;
                            checkAndSyncCurrentMap(true);

                            JsonObject p = findBestElevatorPoint(mMissionSourceMap, true);
                            if (p == null) {
                                p = RobotMapManager.getPlaceByName(mMissionSourceMap, mMissionCabinStation);
                            }
                            if (p == null) {
                                p = RobotMapManager.getPlaceByName(mMissionSourceMap, "TrongThangMay");
                            }
                            if (p != null) {
                                float x = p.get("x").getAsFloat();
                                float y = p.get("y").getAsFloat();
                                float theta = p.has("theta") ? p.get("theta").getAsFloat() : 0.0f;
                                String cabinLabel = p.has("name") ? p.get("name").getAsString() : "TrongThangMay";

                                if (RobotPosePersistenceManager.getInstance() != null) {
                                    RobotPosePersistenceManager.getInstance().applyPoseEstimate(x, y, theta, cabinLabel,
                                            new RobotPosePersistenceManager.RelocalizeCallback() {
                                                @Override
                                                public void onResult(final boolean success, final String msg) {
                                                    mHandler.post(new Runnable() {
                                                        @Override
                                                        public void run() {
                                                            updateLocalizationBadge(true);
                                                            updateMissionStepUI(5,
                                                                    "Đã về " + sourceFloor + " & Khóa vị trí tức thì!",
                                                                    "Cửa thang máy đã mở, bấm nút bên dưới để robot bước ra sảnh và tự động về điểm chờ.",
                                                                    true,
                                                                    "🚪 CỬA THANG ĐÃ MỞ ➔ RA SẢNH & VỀ ĐIỂM CHỜ");
                                                            TTSPlayer.playVietnameseText("Đã về " + sourceFloor
                                                                    + " và định vị thành công. Cửa thang mở, vui lòng cho robot ra ngoài sảnh.",
                                                                    null);
                                                        }
                                                    });
                                                }
                                            });
                                    return;
                                }
                            }

                            updateLocalizationBadge(true);
                            updateMissionStepUI(5,
                                    "Đã về " + sourceFloor + "!",
                                    "Cửa thang máy đã mở, bấm nút bên dưới để robot bước ra sảnh và tự động về điểm chờ.",
                                    true,
                                    "🚪 CỬA THANG ĐÃ MỞ ➔ RA SẢNH & VỀ ĐIỂM CHỜ");
                            TTSPlayer.playVietnameseText(
                                    "Đã về " + sourceFloor + ". Cửa thang mở, vui lòng cho robot ra ngoài sảnh.", null);
                        }
                    }, 1200);
                }
            });
        } else if (mElevatorMissionStep == ElevatorMissionStep.STEP_RETURN_SWITCHING_MAP_AND_RELOCALIZING) {
            // Lượt về: Lăn bánh ra sảnh xuất phát VÀ TỰ ĐỘNG CHẠY TIẾP VỀ STAND-BY POINT!
            mElevatorMissionStep = ElevatorMissionStep.STEP_RETURN_EXITING_AND_GOING_HOME;
            final String sourceFloor = getFriendlyFloorLabel(mMissionSourceMap);
            final String homeStation = findStandbyStationForMap(mMissionSourceMap);

            updateMissionStepUI(5,
                    "Robot đang lăn bánh ra ngoài sảnh: '" + mMissionSourceHallStation + "'...",
                    "Quan sát robot ra khỏi cabin an toàn. Robot sẽ tự động chạy tiếp về điểm chờ '" + homeStation
                            + "'.",
                    false,
                    "ĐANG LĂN BÁNH RA SẢNH...");

            TTSPlayer.playVietnameseText("Cửa thang máy đã mở. Robot đang lăn bánh ra sảnh và tự động trở về điểm chờ.",
                    null);
            Log.i(TAG, "MultiFloorMission Return: Exiting to source hall " + mMissionSourceHallStation);

            navigateToElevatorPoint(mMissionSourceMap, mMissionSourceHallStation, new Runnable() {
                @Override
                public void run() {
                    // RA TỚI SẢNH: TỰ ĐỘNG CHẠY TIẾP VỀ STAND-BY POINT LUÔN!
                    updateMissionStepUI(5,
                            "Đã ra sảnh an toàn ➔ Đang tự động về điểm chờ: '" + homeStation + "'...",
                            "Robot đang tự động di chuyển về vị trí điểm chờ ban đầu.",
                            false,
                            "ĐANG VỀ ĐIỂM CHỜ: " + homeStation);

                    TTSPlayer.playVietnameseText(
                            "Robot đã ra sảnh an toàn. Đang tự động trở về điểm chờ " + homeStation + ".", null);
                    Log.i(TAG, "MultiFloorMission Return: Navigating to standby home " + homeStation);

                    navigateToElevatorPoint(mMissionSourceMap, homeStation, new Runnable() {
                        @Override
                        public void run() {
                            mElevatorMissionStep = ElevatorMissionStep.STEP_RETURN_COMPLETED;
                            updateMissionStepUI(5,
                                    "🎉 HOÀN THÀNH XUẤT SẮC!",
                                    "Robot đã hoàn thành giao hàng liên tầng và trở về điểm chờ '" + homeStation
                                            + "' an toàn!",
                                    true,
                                    "🎉 HOÀN TẤT & ĐÓNG");
                            TTSPlayer.playVietnameseText("Nhiệm vụ hoàn thành xuất sắc! Robot đã trở về điểm chờ "
                                    + homeStation + " an toàn. Sẵn sàng phục vụ!", null);
                        }
                    });
                }
            });
        } else if (mElevatorMissionStep == ElevatorMissionStep.STEP_RETURN_COMPLETED) {
            // Close mission dialog
            if (mElevatorMissionDialog != null) {
                try {
                    mElevatorMissionDialog.dismiss();
                } catch (Throwable ignored) {
                }
                mElevatorMissionDialog = null;
            }
            mElevatorMissionStep = ElevatorMissionStep.IDLE;
            Toast.makeText(getContext(), "🎉 Nhiệm vụ đi thang máy liên tầng đã hoàn thành xuất sắc!",
                    Toast.LENGTH_LONG).show();
        }
    }

    private void startReturnTripFromTable() {
        mElevatorMissionStep = ElevatorMissionStep.STEP_RETURN_GOING_TO_HALL;
        String sourceFloor = getFriendlyFloorLabel(mMissionSourceMap);
        String targetFloor = getFriendlyFloorLabel(mMissionTargetMap);
        String homeStation = findStandbyStationForMap(mMissionSourceMap);

        if (mMissionTvRoute != null) {
            mMissionTvRoute.setText("Lộ trình về: " + targetFloor + " ➔ " + sourceFloor + " (" + homeStation + ")");
        }

        updateMissionStepUI(5,
                "Đang di chuyển ra sảnh chờ thang máy tầng " + targetFloor + "...",
                "Robot đang di chuyển ra sảnh thang máy để đi thang về lại " + sourceFloor + ".",
                false,
                "ĐANG DI CHUYỂN RA SẢNH THANG...");

        TTSPlayer.playVietnameseText(
                "Cảm ơn quý khách. Robot đang di chuyển ra sảnh thang máy để trở về " + sourceFloor + ".", null);
        Log.i(TAG, "MultiFloorMission Return: Going to hall " + mMissionTargetHallStation + " on " + mMissionTargetMap);

        navigateToElevatorPoint(mMissionTargetMap, mMissionTargetHallStation, new Runnable() {
            @Override
            public void run() {
                mElevatorMissionStep = ElevatorMissionStep.STEP_RETURN_ARRIVED_HALL;
                updateMissionStepUI(5,
                        "Đã tới sảnh chờ thang máy!",
                        "Mở cửa buồng thang máy và bấm nút bên dưới để robot tiến vào cabin.",
                        true,
                        "🛗 CỬA THANG ĐÃ MỞ ➔ CHO ROBOT VÀO CABIN");
                TTSPlayer.playVietnameseText("Đã tới sảnh thang máy. Vui lòng mở cửa buồng thang để robot vào trong.",
                        null);
            }
        });
    }

    private String findStandbyStationForMap(String mapName) {
        try {
            JsonObject mapData = RobotMapManager.buildMapDataJson(mapName);
            if (mapData != null && mapData.has("places")) {
                JsonArray places = mapData.getAsJsonArray("places");
                for (JsonElement el : places) {
                    JsonObject obj = el.getAsJsonObject();
                    if (!obj.has("name"))
                        continue;
                    String s = obj.get("name").getAsString();
                    String lower = s.toLowerCase(Locale.ROOT).trim();
                    if (lower.equals("stand-by point") || lower.equals("standby point") || lower.equals("standby")
                            || lower.equals("điểm chờ") || lower.equals("diem cho")) {
                        return s;
                    }
                }
                for (JsonElement el : places) {
                    JsonObject obj = el.getAsJsonObject();
                    if (!obj.has("name"))
                        continue;
                    String s = obj.get("name").getAsString();
                    String lower = s.toLowerCase(Locale.ROOT).trim();
                    if ((lower.contains("stand") || lower.contains("chờ") || lower.contains("cho"))
                            && !lower.contains("chothang") && !lower.contains("chờ thang")
                            && !lower.contains("thang")) {
                        return s;
                    }
                }
                for (JsonElement el : places) {
                    JsonObject obj = el.getAsJsonObject();
                    if (!obj.has("name"))
                        continue;
                    String s = obj.get("name").getAsString();
                    String lower = s.toLowerCase(Locale.ROOT).trim();
                    if (lower.contains("charg") || lower.contains("sạc") || lower.contains("pile")
                            || lower.contains("dock")) {
                        return s;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return "Stand-by Point";
    }

    private void onMissionSkipButtonClicked() {
        if (mElevatorMissionStep == ElevatorMissionStep.STEP_1_GOING_TO_HALL) {
            mElevatorMissionStep = ElevatorMissionStep.STEP_1_ARRIVED_HALL;
            updateMissionStepUI(1,
                    "Đã tới sảnh chờ thang máy!",
                    "Mở cửa buồng thang máy và bấm nút bên dưới để robot tiến vào cabin.",
                    true,
                    "🛗 CỬA THANG ĐÃ MỞ ➔ CHO ROBOT VÀO CABIN");
            TTSPlayer.playVietnameseText("Đã chuyển sang bước tiếp theo. Vui lòng mở cửa buồng thang.", null);
        } else if (mElevatorMissionStep == ElevatorMissionStep.STEP_2_ENTERING_CABIN) {
            mElevatorMissionStep = ElevatorMissionStep.STEP_2_IN_CABIN;
            String targetFloor = getFriendlyFloorLabel(mMissionTargetMap);
            updateMissionStepUI(2,
                    "Robot đã vào trong buồng cabin an toàn!",
                    "Hãy bấm chọn " + targetFloor
                            + " trên bảng điều khiển thang máy. Khi thang tới tầng, bấm nút bên dưới.",
                    true,
                    "🏢 THANG ĐÃ ĐẾN " + targetFloor + " ➔ ĐỔI MAP & ĐỊNH VỊ");
            TTSPlayer.playVietnameseText(
                    "Robot đã ở trong buồng cabin. Vui lòng điều khiển thang lên " + targetFloor + ".", null);
        } else if (mElevatorMissionStep == ElevatorMissionStep.STEP_3_SWITCHING_MAP_AND_RELOCALIZING ||
                mElevatorMissionStep == ElevatorMissionStep.STEP_4_EXITING_AND_GOING_TO_TABLE) {
            mElevatorMissionStep = ElevatorMissionStep.STEP_4_DELIVERING_AT_TABLE;
            String sourceFloor = getFriendlyFloorLabel(mMissionSourceMap);
            updateMissionStepUI(4,
                    "🎉 ĐÃ TỚI BÀN '" + mMissionTargetStation + "' - KÍNH MỜI NHẬN MÓN!",
                    "Kính mời quý khách nhận món trên khay. Sau khi lấy món, bấm nút bên dưới để robot tự động về điểm chờ "
                            + sourceFloor + ".",
                    true,
                    "✅ ĐÃ LẤY MÓN ➔ VỀ LẠI " + sourceFloor.toUpperCase());
        } else if (mElevatorMissionStep == ElevatorMissionStep.STEP_4_DELIVERING_AT_TABLE) {
            startReturnTripFromTable();
        } else if (mElevatorMissionStep == ElevatorMissionStep.STEP_RETURN_GOING_TO_HALL) {
            mElevatorMissionStep = ElevatorMissionStep.STEP_RETURN_ARRIVED_HALL;
            updateMissionStepUI(5,
                    "Đã tới sảnh chờ thang máy!",
                    "Mở cửa buồng thang máy và bấm nút bên dưới để robot tiến vào cabin.",
                    true,
                    "🛗 CỬA THANG ĐÃ MỞ ➔ CHO ROBOT VÀO CABIN");
        } else if (mElevatorMissionStep == ElevatorMissionStep.STEP_RETURN_ENTERING_CABIN) {
            mElevatorMissionStep = ElevatorMissionStep.STEP_RETURN_IN_CABIN;
            String sourceFloor = getFriendlyFloorLabel(mMissionSourceMap);
            updateMissionStepUI(5,
                    "Robot đã vào trong buồng cabin an toàn!",
                    "Hãy bấm chọn " + sourceFloor
                            + " trên bảng điều khiển thang máy. Khi thang tới tầng, bấm nút bên dưới.",
                    true,
                    "🏢 THANG ĐÃ VỀ " + sourceFloor.toUpperCase() + " ➔ ĐỔI MAP & ĐỊNH VỊ");
        } else if (mElevatorMissionStep == ElevatorMissionStep.STEP_RETURN_SWITCHING_MAP_AND_RELOCALIZING ||
                mElevatorMissionStep == ElevatorMissionStep.STEP_RETURN_EXITING_AND_GOING_HOME) {
            mElevatorMissionStep = ElevatorMissionStep.STEP_RETURN_COMPLETED;
            String home = findStandbyStationForMap(mMissionSourceMap);
            updateMissionStepUI(5,
                    "🎉 HOÀN THÀNH XUẤT SẮC!",
                    "Robot đã hoàn thành giao hàng liên tầng và trở về điểm chờ '" + home + "' an toàn!",
                    true,
                    "🎉 HOÀN TẤT & ĐÓNG");
        }
    }

    private void updateMissionStepUI(int stepIndex, String title, String detail, boolean actionEnabled,
            String actionText) {
        if (mMissionTvStepBadge != null) {
            boolean isReturn = (mElevatorMissionStep == ElevatorMissionStep.STEP_RETURN_GOING_TO_HALL ||
                    mElevatorMissionStep == ElevatorMissionStep.STEP_RETURN_ARRIVED_HALL ||
                    mElevatorMissionStep == ElevatorMissionStep.STEP_RETURN_ENTERING_CABIN ||
                    mElevatorMissionStep == ElevatorMissionStep.STEP_RETURN_IN_CABIN ||
                    mElevatorMissionStep == ElevatorMissionStep.STEP_RETURN_SWITCHING_MAP_AND_RELOCALIZING ||
                    mElevatorMissionStep == ElevatorMissionStep.STEP_RETURN_EXITING_AND_GOING_HOME ||
                    mElevatorMissionStep == ElevatorMissionStep.STEP_RETURN_COMPLETED);
            if (isReturn) {
                mMissionTvStepBadge.setText("LƯỢT VỀ (BƯỚC 5)");
            } else {
                mMissionTvStepBadge.setText("BƯỚC " + stepIndex + "/5");
            }
        }
        if (mMissionTvStatusTitle != null) {
            mMissionTvStatusTitle.setText(title);
        }
        if (mMissionTvStatusDetail != null) {
            mMissionTvStatusDetail.setText(detail);
        }
        if (mMissionBtnAction != null) {
            mMissionBtnAction.setText(actionText);
            mMissionBtnAction.setEnabled(actionEnabled);
            mMissionBtnAction.setAlpha(actionEnabled ? 1.0f : 0.6f);
        }

        // Update 5 pills style
        updateStepPill(mMissionTvStep1, stepIndex == 1, stepIndex > 1);
        updateStepPill(mMissionTvStep2, stepIndex == 2, stepIndex > 2);
        updateStepPill(mMissionTvStep3, stepIndex == 3, stepIndex > 3);
        updateStepPill(mMissionTvStep4, stepIndex == 4, stepIndex > 4);
        updateStepPill(mMissionTvStep5, stepIndex == 5, false);
    }

    private void updateStepPill(TextView pill, boolean isActive, boolean isCompleted) {
        if (pill == null)
            return;
        if (isActive) {
            pill.setBackgroundResource(R.drawable.bg_btn_table_selected);
            pill.setTextColor(Color.WHITE);
            pill.setTypeface(null, Typeface.BOLD);
        } else if (isCompleted) {
            pill.setBackgroundResource(R.drawable.bg_badge_emerald);
            pill.setTextColor(Color.parseColor("#065F46"));
            pill.setTypeface(null, Typeface.NORMAL);
        } else {
            pill.setBackgroundResource(R.drawable.bg_station_glass_button);
            pill.setTextColor(Color.parseColor("#94A3B8"));
            pill.setTypeface(null, Typeface.NORMAL);
        }
    }

    private void abortElevatorMission() {
        try {
            if (RobotApi.getInstance().isApiConnectedService()) {
                RobotApi.getInstance().stopNavigation(0);
            }
        } catch (Throwable ignored) {
        }

        TTSPlayer.playVietnameseText("Đã hủy nhiệm vụ đi thang máy.", null);
        mElevatorMissionStep = ElevatorMissionStep.IDLE;
        if (mElevatorMissionDialog != null) {
            try {
                mElevatorMissionDialog.dismiss();
            } catch (Throwable ignored) {
            }
            mElevatorMissionDialog = null;
        }
        Toast.makeText(getContext(), "🛑 Đã hủy nhiệm vụ liên tầng!", Toast.LENGTH_SHORT).show();
    }

    private void navigateToElevatorPoint(final String mapName, final String destName, final Runnable onArrival) {
        try {
            if (!RobotApi.getInstance().isApiConnectedService()) {
                Toast.makeText(getContext(), "CoreService chưa kết nối!", Toast.LENGTH_SHORT).show();
                return;
            }

            final String activeMap = !TextUtils.isEmpty(mapName) ? mapName : mCurrentMap;
            final boolean isCabin = destName.toLowerCase().contains("trong")
                    || destName.toLowerCase().contains("cabin");
            final boolean isHall = !isCabin && (destName.toLowerCase().contains("cho")
                    || destName.toLowerCase().contains("sanh") || destName.toLowerCase().contains("thang"));
            final boolean isElevatorTarget = isCabin || isHall;

            // 1. Direct name lookup first (ensures exact ChoThangMay or TrongThangMay
            // coordinates are used)
            JsonObject p = RobotMapManager.getPlaceByName(activeMap, destName);

            // 2. Strict elevator search only if not found by exact name
            if (p == null && isElevatorTarget) {
                p = findBestElevatorPoint(activeMap, isCabin);
            }

            // 3. Fallback to live CoreService places directly
            if (p == null && RobotApi.getInstance().isApiConnectedService()) {
                try {
                    List<com.ainirobot.coreservice.client.actionbean.Pose> livePlaces = RobotApi.getInstance()
                            .getPlaceList();
                    if (livePlaces != null && !livePlaces.isEmpty()) {
                        String cTarget = RobotMapManager.canonicalize(destName);
                        for (com.ainirobot.coreservice.client.actionbean.Pose lp : livePlaces) {
                            if (lp == null || TextUtils.isEmpty(lp.getName()))
                                continue;
                            String cLp = RobotMapManager.canonicalize(lp.getName());
                            boolean matches = cLp.equals(cTarget) || cLp.contains(cTarget) || cTarget.contains(cLp);
                            if (!matches && isElevatorTarget) {
                                if (isCabin) {
                                    matches = cLp.contains("trongthang") || cLp.contains("cabin")
                                            || cLp.contains("buongthang")
                                            || (cLp.contains("trong") && cLp.contains("thang"))
                                            || cLp.contains("trongtm")
                                            || cLp.contains("diemtrong");
                                } else {
                                    matches = cLp.contains("chothang") || cLp.contains("sanhthang")
                                            || (cLp.contains("cho") && cLp.contains("thang")) || cLp.contains("chotm")
                                            || cLp.contains("sanhcho") || cLp.contains("diemcho");
                                }
                            }
                            if (matches) {
                                p = new JsonObject();
                                p.addProperty("name", lp.getName());
                                p.addProperty("x", Math.round(lp.getX() * 100.0) / 100.0);
                                p.addProperty("y", Math.round(lp.getY() * 100.0) / 100.0);
                                p.addProperty("theta", Math.round(lp.getTheta() * 100.0) / 100.0);
                                Log.i(TAG, "Found target '" + destName + "' from CoreService live poses: "
                                        + lp.getName() + " -> (" + lp.getX() + ", " + lp.getY() + ")");
                                break;
                            }
                        }
                    }
                } catch (Throwable ignored) {
                }
            }

            if (p == null && isCabin) {
                p = RobotMapManager.getUniversalCabinPoint();
                if (p != null) {
                    Log.i(TAG,
                            "navigateToElevatorPoint: Adopted universal cabin point for map '" + activeMap + "': " + p);
                }
            }

            if (p == null) {
                Log.w(TAG, "navigateToElevatorPoint: Point '" + destName + "' not found on map '" + activeMap + "'!");
                try {
                    JsonObject md = RobotMapManager.buildMapDataJson(activeMap);
                    if (md != null && md.has("places")) {
                        Log.w(TAG,
                                "Available places on '" + activeMap + "': " + md.getAsJsonArray("places").toString());
                    }
                } catch (Throwable ignored) {
                }
                mHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        Toast.makeText(getContext(),
                                "⚠️ Không tìm thấy điểm '" + destName + "' trên map '" + activeMap
                                        + "'. Vui lòng kiểm tra lại điểm hoặc bấm '⏩ BỎ QUA BƯỚC NÀY'.",
                                Toast.LENGTH_LONG).show();
                    }
                });
                return;
            }

            final String actualDest = p.has("name") ? p.get("name").getAsString() : destName;
            final Float posX = p.has("x") ? p.get("x").getAsFloat() : null;
            final Float posY = p.has("y") ? p.get("y").getAsFloat() : null;
            final Float posTheta = p.has("theta") ? p.get("theta").getAsFloat() : 0.0f;

            Log.i(TAG, "navigateToElevatorPoint: Navigating to '" + actualDest + "' on map '" + activeMap
                    + "' -> coords=(" + posX + ", " + posY + "), isCabin=" + isCabin + ", isHall=" + isHall);

            // 1. Proximity check bằng tọa độ SLAM thực tế thời gian thực (chỉ hợp lệ khi
            // robot ĐANG ĐƯỢC ĐỊNH VỊ)
            try {
                if (RobotApi.getInstance().isApiConnectedService() && RobotApi.getInstance().isRobotEstimate()) {
                    com.ainirobot.coreservice.client.actionbean.Pose livePose = RobotApi.getInstance().getCurrentPose();
                    if (livePose != null && posX != null && posY != null) {
                        boolean isNonZero = Math.abs(livePose.getX()) > 0.05 || Math.abs(livePose.getY()) > 0.05;
                        if (isNonZero) {
                            double dist = Math.hypot(livePose.getX() - posX, livePose.getY() - posY);
                            double arrivalDist = isCabin ? 0.35 : 0.70;
                            if (dist < arrivalDist) {
                                Log.i(TAG, "navigateToElevatorPoint: Robot đã ở sát vị trí thực tế " + actualDest
                                        + " (dist=" + dist + "m < " + arrivalDist + "m). Hoàn tất bước!");
                                mHandler.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        Toast.makeText(getContext(), "✅ Robot đã ở sát điểm '" + actualDest + "' ("
                                                + String.format(Locale.US, "%.2f", dist) + "m). Chuyển bước tiếp!",
                                                Toast.LENGTH_SHORT).show();
                                        if (onArrival != null)
                                            onArrival.run();
                                    }
                                });
                                return;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
            }

            // 2. Dừng điều hướng cũ và BẢO ĐẢM RADAR LIDAR ĐANG HOẠT ĐỘNG (TUYỆT ĐỐI KHÔNG
            // TẮT RADAR)
            try {
                RobotApi.getInstance().stopNavigation(0);
            } catch (Throwable ignored) {
            }
            try {
                RobotApi.getInstance().updateRadarStatus(0, true, null);
            } catch (Throwable ignored) {
            }

            final float spd = (mSpeedFast > 0.1f) ? mSpeedFast : 0.6f;

            // 3. ĐỐI VỚI TRONG BUỒNG THANG (isCabin = true): Dùng Pose Navigation với khe
            // hẹp (obsDist=0.25m, safeDistance=1) để vào lọt cửa thang!
            if (isCabin && posX != null && posY != null) {
                mHandler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        startPoseNavigation(actualDest, posX, posY, posTheta, true, onArrival);
                    }
                }, 150);
                return;
            }

            // 4. ĐỐI VỚI ĐIỂM CHỜ SẢNH (ChoThangMay) VÀ BÀN GIAO MÓN: Ưu tiên điều hướng
            // tên điểm chuẩn RobotOS (tránh bẫy khe hẹp)
            Log.i(TAG, "navigateToElevatorPoint: Using standard station navigation to '" + actualDest + "' (speed="
                    + spd + ")...");
            int ret = RobotApi.getInstance().startNavigation(0, actualDest, 1.0, (double) spd, 90 * 1000,
                    new ActionListener() {
                        @Override
                        public void onResult(int status, String responseString) throws RemoteException {
                            Log.i(TAG,
                                    "startNavigation (" + actualDest + ") onResult: " + status + ", " + responseString);
                            boolean isSuccess = (status == Definition.RESULT_OK
                                    && "true".equalsIgnoreCase(responseString))
                                    || "succeed".equalsIgnoreCase(responseString);
                            if (isSuccess) {
                                mHandler.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (onArrival != null)
                                            onArrival.run();
                                    }
                                });
                            } else {
                                Log.w(TAG, "startNavigation by name to " + actualDest + " failed: status=" + status
                                        + ", resp=" + responseString + ". Trying pose fallback...");
                                if (posX != null && posY != null) {
                                    startPoseNavigation(actualDest, posX, posY, posTheta, false, onArrival);
                                } else {
                                    handleNavFailed(actualDest, responseString);
                                }
                            }
                        }

                        @Override
                        public void onError(int errorCode, String errorString) throws RemoteException {
                            Log.e(TAG, "startNavigation (" + actualDest + ") onError: " + errorCode + ", " + errorString
                                    + ". Trying pose fallback...");
                            if (errorCode == Definition.ERROR_IN_DESTINATION || errorCode == -113) {
                                Log.i(TAG, "startNavigation already in destination (-113) to " + actualDest);
                                mHandler.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (onArrival != null)
                                            onArrival.run();
                                    }
                                });
                                return;
                            }
                            if (posX != null && posY != null) {
                                startPoseNavigation(actualDest, posX, posY, posTheta, false, onArrival);
                            } else {
                                handleNavFailed(actualDest, errorString);
                            }
                        }

                        @Override
                        public void onStatusUpdate(int status, String data) throws RemoteException {
                        }
                    });

            if (ret < 0 && posX != null && posY != null) {
                startPoseNavigation(actualDest, posX, posY, posTheta, false, onArrival);
            }

        } catch (Throwable t) {
            Log.e(TAG, "navigateToElevatorPoint error: " + t.getMessage(), t);
        }
    }

    private void startPoseNavigation(final String destName, float posX, float posY, Float posTheta,
            boolean isCabinTarget, final Runnable onArrival) {
        double maxDist = isCabinTarget ? 0.35 : 0.80;
        double obsDist = isCabinTarget ? 0.25 : 0.35; // 25cm door clearance for cabin
        float spd = (mSpeedFast > 0.1f) ? mSpeedFast : 0.6f;
        Pose navPose = new Pose(posX, posY, posTheta != null ? posTheta : 0f, destName);
        navPose.setNoDirectionalParking(true);
        navPose.setIgnoreDistance(true);
        if (isCabinTarget) {
            navPose.setSafeDistance(1); // 1 = narrow passage mode only for cabin
        }

        Log.i(TAG, "startPoseNavigation: " + navPose + ", maxDist=" + maxDist + ", obsDist=" + obsDist);
        try {
            int ret = RobotApi.getInstance().startNavigation(0, navPose, maxDist, obsDist, 0.0, 90 * 1000,
                    new ActionListener() {
                        @Override
                        public void onResult(int status, String responseString) throws RemoteException {
                            Log.i(TAG, "startPoseNavigation (" + destName + ") onResult: " + status + ", "
                                    + responseString);
                            boolean isSuccess = (status == Definition.RESULT_OK
                                    && "true".equalsIgnoreCase(responseString))
                                    || "succeed".equalsIgnoreCase(responseString);
                            if (isSuccess) {
                                mHandler.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (onArrival != null)
                                            onArrival.run();
                                    }
                                });
                            } else {
                                Log.w(TAG, "startPoseNavigation onResult failed: " + responseString
                                        + ", fallback to named navigation...");
                                fallbackNamedNavigation(destName, onArrival);
                            }
                        }

                        @Override
                        public void onError(int errorCode, String errorString) throws RemoteException {
                            Log.e(TAG, "startPoseNavigation (" + destName + ") onError: " + errorCode + ", "
                                    + errorString);
                            if (errorCode == Definition.ERROR_IN_DESTINATION || errorCode == -113) {
                                Log.i(TAG, "startPoseNavigation already in destination (-113) to " + destName);
                                mHandler.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (onArrival != null)
                                            onArrival.run();
                                    }
                                });
                                return;
                            }
                            fallbackNamedNavigation(destName, onArrival);
                        }

                        @Override
                        public void onStatusUpdate(int status, String data) throws RemoteException {
                        }
                    });

            if (ret < 0) {
                Log.w(TAG, "startPoseNavigation ret=" + ret + ", fallback to standard pose...");
                RobotApi.getInstance().startNavigation(0, navPose, maxDist, (double) spd, 90 * 1000,
                        new ActionListener() {
                            @Override
                            public void onResult(int status, String responseString) throws RemoteException {
                                boolean isSuccess = (status == Definition.RESULT_OK
                                        && "true".equalsIgnoreCase(responseString))
                                        || "succeed".equalsIgnoreCase(responseString);
                                if (isSuccess) {
                                    mHandler.post(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (onArrival != null)
                                                onArrival.run();
                                        }
                                    });
                                } else {
                                    fallbackNamedNavigation(destName, onArrival);
                                }
                            }

                            @Override
                            public void onError(int errorCode, String errorString) throws RemoteException {
                                if (errorCode == Definition.ERROR_IN_DESTINATION || errorCode == -113) {
                                    Log.i(TAG, "startNavigation standard pose already in destination (-113) to "
                                            + destName);
                                    mHandler.post(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (onArrival != null)
                                                onArrival.run();
                                        }
                                    });
                                    return;
                                }
                                fallbackNamedNavigation(destName, errorString != null ? onArrival : null);
                            }

                            @Override
                            public void onStatusUpdate(int status, String data) throws RemoteException {
                            }
                        });
            }
        } catch (Throwable t) {
            Log.e(TAG, "startPoseNavigation exception: " + t.getMessage(), t);
            fallbackNamedNavigation(destName, onArrival);
        }
    }

    private void handleNavFailed(final String destName, final String reason) {
        mHandler.post(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(getContext(),
                        "⚠️ Không thể tới điểm '" + destName + "'. Vui lòng kiểm tra lại vị trí và vật cản.",
                        Toast.LENGTH_LONG).show();
                TTSPlayer.playVietnameseText("Không thể tới điểm " + destName + ", chú ý vật cản xung quanh.", null);
            }
        });
    }

    private void fallbackNamedNavigation(final String dest, final Runnable onArrival) {
        float spd = (mSpeedFast > 0.1f) ? mSpeedFast : 0.6f;
        RobotApi.getInstance().startNavigation(0, dest, 0.75, (double) spd, 90 * 1000, new ActionListener() {
            @Override
            public void onResult(int status, String responseString) throws RemoteException {
                Log.i(TAG, "fallbackNamedNavigation (" + dest + ") onResult: " + status + ", " + responseString);
                boolean isSuccess = (status == Definition.RESULT_OK && "true".equalsIgnoreCase(responseString))
                        || "succeed".equalsIgnoreCase(responseString);
                if (isSuccess) {
                    mHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (onArrival != null)
                                onArrival.run();
                        }
                    });
                } else {
                    handleNavFailed(dest, responseString);
                }
            }

            @Override
            public void onError(int errorCode, String errorString) throws RemoteException {
                Log.e(TAG, "fallbackNamedNavigation (" + dest + ") onError: " + errorCode + ", " + errorString);
                if (errorCode == Definition.ERROR_IN_DESTINATION || errorCode == -113) {
                    Log.i(TAG, "fallbackNamedNavigation already in destination (-113) to " + dest);
                    mHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (onArrival != null)
                                onArrival.run();
                        }
                    });
                    return;
                }
                handleNavFailed(dest, errorString);
            }

            @Override
            public void onStatusUpdate(int status, String data) throws RemoteException {
            }
        });
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        if (mCloudStatusListener != null) {
            com.ainirobot.robotos.cloud.CloudRobotManager.getInstance().removeListener(mCloudStatusListener);
            mCloudStatusListener = null;
        }
        if (mElevatorMissionDialog != null) {
            try {
                mElevatorMissionDialog.dismiss();
            } catch (Throwable ignored) {
            }
            mElevatorMissionDialog = null;
        }
        RobotMapManager.removeOnMapPlacesChangedListener(mMapPlacesListener);
        if (mBatteryReceiver != null) {
            try {
                if (getContext() != null) {
                    getContext().unregisterReceiver(mBatteryReceiver);
                }
            } catch (Throwable ignored) {
            }
            mBatteryReceiver = null;
        }
        if (mIsScanning360) {
            stop360ScanRelocalize(false);
        }
        if (mLocalizationCheckerRunnable != null) {
            mHandler.removeCallbacks(mLocalizationCheckerRunnable);
            mLocalizationCheckerRunnable = null;
        }
        if (RobotPosePersistenceManager.getInstance() != null) {
            RobotPosePersistenceManager.getInstance().stopPeriodicTracking();
        }
        if (mArrivalTimer != null) {
            mArrivalTimer.cancel();
            mArrivalTimer = null;
        }
        if (mDrawerTimer != null) {
            mDrawerTimer.cancel();
            mDrawerTimer = null;
        }
        try {
            if (mEmergencyListener != null && RobotApi.getInstance().isApiConnectedService()) {
                RobotApi.getInstance().unregisterStatusListener(mEmergencyListener);
            }
        } catch (Throwable ignored) {
        }
    }
}
