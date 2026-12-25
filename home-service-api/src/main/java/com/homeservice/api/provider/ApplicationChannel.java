package com.homeservice.api.provider;

/** How an application reached us (Design §7.3 step 1). Staff record all but {@link #APP}. */
public enum ApplicationChannel {

	APP,

	FIELD_AGENT,

	REFERRAL,

	WALK_IN

}
