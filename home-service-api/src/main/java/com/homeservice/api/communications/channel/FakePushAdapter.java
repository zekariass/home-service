package com.homeservice.api.communications.channel;

import com.homeservice.api.communications.NotificationChannel;

/** The fake push adapter: records messages, sends nothing. Local and test profiles only. */
public class FakePushAdapter extends FakeChannelAdapter {

	public FakePushAdapter() {
		super(NotificationChannel.PUSH);
	}

}
