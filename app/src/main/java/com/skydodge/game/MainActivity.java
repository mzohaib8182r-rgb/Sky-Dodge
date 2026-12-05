package com.skydodge.game;

import android.app.Activity;
import android.os.Bundle;
import android.view.WindowManager;

import com.google.android.gms.ads.AdError;
import com.google.android.gms.ads.AdRequest;
import com.google.android.gms.ads.FullScreenContentCallback;
import com.google.android.gms.ads.LoadAdError;
import com.google.android.gms.ads.MobileAds;
import com.google.android.gms.ads.OnUserEarnedRewardListener;
import com.google.android.gms.ads.initialization.InitializationStatus;
import com.google.android.gms.ads.initialization.OnInitializationCompleteListener;
import com.google.android.gms.ads.interstitial.InterstitialAd;
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback;
import com.google.android.gms.ads.rewarded.RewardItem;
import com.google.android.gms.ads.rewarded.RewardedAd;
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback;

public class MainActivity extends Activity implements GameView.AdHost {

    private static final String INTERSTITIAL_AD_UNIT_ID = "ca-app-pub-3274352015262350/1027756497";
    private static final String REWARDED_AD_UNIT_ID = "ca-app-pub-3274352015262350/1504294489";
    private static final int INTERSTITIAL_EVERY_N_ROUNDS = 2;

    private GameView gameView;
    private InterstitialAd interstitialAd;
    private RewardedAd rewardedAd;
    private boolean interstitialLoading;
    private boolean rewardedLoading;
    private int roundsSinceInterstitial;
    private InAppUpdater inAppUpdater;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        MobileAds.initialize(this, new OnInitializationCompleteListener() {
            @Override
            public void onInitializationComplete(InitializationStatus initializationStatus) {
                loadInterstitial();
                loadRewarded();
            }
        });
        gameView = new GameView(this, this);
        setContentView(gameView);
        inAppUpdater = new InAppUpdater(this);
        inAppUpdater.checkForUpdates();
    }

    private void loadInterstitial() {
        if (isFinishing() || isDestroyed() || interstitialAd != null || interstitialLoading) {
            return;
        }
        interstitialLoading = true;
        InterstitialAd.load(this, INTERSTITIAL_AD_UNIT_ID, new AdRequest.Builder().build(),
                new InterstitialAdLoadCallback() {
                    @Override
                    public void onAdLoaded(InterstitialAd ad) {
                        interstitialLoading = false;
                        interstitialAd = ad;
                    }

                    @Override
                    public void onAdFailedToLoad(LoadAdError loadAdError) {
                        interstitialLoading = false;
                        interstitialAd = null;
                    }
                });
    }

    private void loadRewarded() {
        if (isFinishing() || isDestroyed() || rewardedAd != null || rewardedLoading) {
            return;
        }
        rewardedLoading = true;
        RewardedAd.load(this, REWARDED_AD_UNIT_ID, new AdRequest.Builder().build(),
                new RewardedAdLoadCallback() {
                    @Override
                    public void onAdLoaded(RewardedAd ad) {
                        rewardedLoading = false;
                        rewardedAd = ad;
                    }

                    @Override
                    public void onAdFailedToLoad(LoadAdError loadAdError) {
                        rewardedLoading = false;
                        rewardedAd = null;
                    }
                });
    }

    @Override
    public void onRoundFinished() {
        roundsSinceInterstitial++;
        if (interstitialAd == null) {
            loadInterstitial();
        }
    }

    @Override
    public void maybeShowInterstitial(final Runnable onContinue) {
        if (roundsSinceInterstitial >= INTERSTITIAL_EVERY_N_ROUNDS && interstitialAd != null) {
            roundsSinceInterstitial = 0;
            final InterstitialAd ad = interstitialAd;
            interstitialAd = null;
            ad.setFullScreenContentCallback(new FullScreenContentCallback() {
                @Override
                public void onAdDismissedFullScreenContent() {
                    loadInterstitial();
                    if (onContinue != null) {
                        onContinue.run();
                    }
                }

                @Override
                public void onAdFailedToShowFullScreenContent(AdError adError) {
                    loadInterstitial();
                    if (onContinue != null) {
                        onContinue.run();
                    }
                }
            });
            try {
                ad.show(this);
            } catch (Exception exception) {
                loadInterstitial();
                if (onContinue != null) {
                    onContinue.run();
                }
            }
        } else {
            if (interstitialAd == null) {
                loadInterstitial();
            }
            if (onContinue != null) {
                onContinue.run();
            }
        }
    }

    @Override
    public boolean isRewardedReady() {
        return rewardedAd != null;
    }

    @Override
    public void ensureRewardedLoaded() {
        if (rewardedAd == null) {
            loadRewarded();
        }
    }

    @Override
    public void showRewarded(final Runnable onReward) {
        final RewardedAd ad = rewardedAd;
        if (ad == null) {
            loadRewarded();
            return;
        }
        rewardedAd = null;
        ad.setFullScreenContentCallback(new FullScreenContentCallback() {
            @Override
            public void onAdDismissedFullScreenContent() {
                loadRewarded();
            }

            @Override
            public void onAdFailedToShowFullScreenContent(AdError adError) {
                loadRewarded();
            }
        });
        try {
            ad.show(this, new OnUserEarnedRewardListener() {
                @Override
                public void onUserEarnedReward(RewardItem rewardItem) {
                    if (onReward != null) {
                        onReward.run();
                    }
                }
            });
        } catch (Exception exception) {
            loadRewarded();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (gameView != null) {
            gameView.resume();
        }
        if (inAppUpdater != null) {
            inAppUpdater.onResume();
        }
    }

    @Override
    protected void onPause() {
        if (gameView != null) {
            gameView.pause();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (inAppUpdater != null) {
            inAppUpdater.onDestroy();
        }
        super.onDestroy();
    }
}
