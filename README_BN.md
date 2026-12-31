# 𝗛𝗔𝗦𝗔𝗡 𝗔𝗨𝗧𝗢 𝗖𝗔𝗟𝗟 & 𝗔𝗨𝗧𝗢 𝗖𝗔𝗟𝗟 𝗔𝗗𝗠𝗜𝗡 𝗛𝗔𝗦𝗔𝗡 — GitHub APK Build Guide (বাংলা নির্দেশিকা)

## সাউন্ড সিস্টেম: 𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞
সমস্ত অডিও ও মাইক বুস্টার সিস্টেম **𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞** নামে একীভূত করা হয়েছে। কলে উঠলেই অটোমেটিক হাই-সাউন্ড মাইক ও স্পিকার চালু হবে।

## প্রজেক্টের ফাইলগুলোর সিরিয়াল লিস্ট
01. `.github/workflows/build-apk.yml` — GitHub Actions দিয়ে অটোমেটিক APK বিল্ড ও আইকন সেটআপ
02. `settings.gradle` — মেইন অ্যাপ (`:app`) ও এডমিন অ্যাপ (`:admin_app`)
03. `build.gradle` — Gradle প্লাগইন কনফিগ
04. `gradle.properties` — AndroidX কনফিগ
05. `app/build.gradle` — SDK ও `androidx.webkit` মাল্টি-প্রোফাইল ডিপেন্ডেন্সি
06. `app/src/main/AndroidManifest.xml` — মাইক, ক্যামেরা, ইন্টারনেট ও স্পিকার পারমিশন
07. `app/src/main/java/com/hasan/autocall/MainActivity.java` — এনিমেটেড টাইটেল, ALL CALL / CALL END, ZIP প্যাক ও 4 বক্স কন্ট্রোল
08. `app/src/main/java/com/hasan/autocall/DesktopWebViewFactory.java` — ডেস্কটপ সাইট, কিবোর্ড ফোকাস, কুকি ফ্লাশ ও ইন-বক্স কল
09. `app/src/main/java/com/hasan/autocall/HasanMickBoostEngine.java` — **𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞** Android নেটিভ `LoudnessEnhancer`
10. `app/src/main/java/com/hasan/autocall/HasanMickInjector.java` — **𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞** JS, ZIP মাইক ও গ্রুপ-কল স্ক্রিপ্ট ইনজেক্টর
11. `app/src/main/java/com/hasan/autocall/MessengerBridge.java` — 4 বক্স একসাথে কল/এন্ড ও স্পিকার ব্রিজ
12. `app/src/main/assets/voice/hasan_mick_core.js` — **𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞** Core Voice Engine (Always-On)
13. `app/src/main/assets/voice/hasan_mick_mixer.js` — **𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞** All-Frames Audio Mixer (Always-On)
14. `app/src/main/res/drawable/bg_box_cyan.xml` — সায়ান গ্লো বক্স বর্ডার
15. `app/src/main/res/layout/activity_main.xml` — পরিষ্কার 4-রো টুলবার সহ 4 বক্স লেআউট (ID 1–4, LOGIN, DESK ON, 100%, SPK, CALL, END)
16. `app/src/main/res/values/strings.xml` — অ্যাপের নাম রিসোর্স
17. `app/src/main/res/values/styles.xml` — ডার্ক থিম ও `HasanFlatBtn` আন-ক্লিপড বাটন স্টাইল
18. `admin_app/build.gradle` — এডমিন অ্যাপ Gradle
19. `admin_app/src/main/AndroidManifest.xml` — সেম আইকন যুক্ত এডমিন ম্যানিফেস্ট
20. `admin_app/src/main/java/com/hasan/autocall/admin/AdminMainActivity.java` — স্থায়ী লগইন, শুধুমাত্র আসল ফোন ও পার্মানেন্ট অ্যাপ্রুভাল সহ এডমিন অ্যাক্টিভিটি
21. `admin_app/src/main/res/layout/activity_admin.xml` — এডমিন অ্যাপ লেআউট (Logout, Approve All, All ON, All OFF)
22. `app/src/main/java/com/hasan/autocall/LicenseGateActivity.java` — স্থায়ী অ্যাপ্রুভাল ক্যাশ সহ পেন্ডিং অ্যাপ্রুভাল ও রিমোট লক গেট
23. `app/src/main/java/com/hasan/autocall/HasanMickMicHub.java` — 4 বক্সের জন্য একক HD মাইক্রোফোন ব্রডকাস্ট হাব
24. `README_BN.md` — বাংলা গাইড
25. `app/src/main/java/com/hasan/autocall/ZipPackManager.java` — যেকোনো `.zip` ফাইল নিরাপদভাবে ইমপোর্ট, মাইক `.js` অটো-ইনজেক্ট ও অডিও লুপ প্লেয়ার

## 4 বক্সে Messenger ID লগিন ও ইন-বক্স কল
প্রতিটি বক্সে আলাদা `ProfileStore` সেশন (`hasan_profile_box_1..4`) ও আলাদা `CookieManager` ফ্লাশ ব্যবহার করা হয়েছে। `window.open`, `target="_blank"`, `intent://`, `fb-messenger://` ও ফুলস্ক্রিন ভিডিও ওভারলে ব্লক করে সব লগিন, 2FA ও অডিও/ভিডিও কল প্রতিটি বক্সের ভিতরেই রাখা হয়েছে — আলাদা কোনো অ্যাপ বা ইন্টারফেস খুলবে না।

## 4 বক্সে একই হাই-কোয়ালিটি সাউন্ড (𝗛𝗔𝗦𝗔𝗡 𝗠𝗜𝗖𝗞 Unified Hub)
`HasanMickMicHub.java` একক নেটিভ `AudioRecord` (24kHz/16kHz wideband + echo canceler + noise suppressor + soft limiter) দিয়ে আপনার কণ্ঠ একবার ধারণ করে একসাথে 4টি বক্সেই একই পরিষ্কার ও হাই-লাউডনেস সাউন্ড পাঠায়। ফলে কোনো মাইক কনফ্লিক্ট হয় না এবং বিপরীত পাশের সবাই উচ্চ ও পরিষ্কার সাউন্ড শুনতে পায়।

## লাইভ রিমোট-লক সার্ভার (আগে থেকেই সেট করা)
- **Sync API URL**: `https://hasan-auto-call-997.ai.studio/api/devices` (ইতোমধ্যে `AdminMainActivity.java` ও `LicenseGateActivity.java`-তে বসানো আছে)
- মেইন অ্যাপ খুললেই ফোনটি অটোমেটিক সার্ভারের **Pending** তালিকায় যুক্ত হবে।
- ওয়েবের **Admin App** ট্যাবে গিয়ে অথবা `ADMIN_PASSCODE` সিক্রেটে আপনার এডমিন পাসওয়ার্ড সেট করুন — একই পাসওয়ার্ড দিয়ে Android এডমিন অ্যাপে সাইন-ইন করে সব ফোন ON/OFF বা টাইম সেট করতে পারবেন।
