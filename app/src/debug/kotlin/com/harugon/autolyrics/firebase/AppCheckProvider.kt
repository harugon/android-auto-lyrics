package com.harugon.autolyrics.firebase

import com.google.firebase.appcheck.AppCheckProviderFactory
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory

/** デバッグ版は、Logcatに出るトークンをFirebaseコンソールに登録して使う。 */
internal fun appCheckProvider(): AppCheckProviderFactory = DebugAppCheckProviderFactory.getInstance()
