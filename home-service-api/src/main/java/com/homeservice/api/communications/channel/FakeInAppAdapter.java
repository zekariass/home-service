package com.homeservice.api.communications.channel;

import com.homeservice.api.communications.NotificationChannel;

/** The fake in-app inbox adapter: records messages, sends nothing. Local and test profiles only. */
public class FakeInAppAdapter extends FakeChannelAdapter {

	public FakeInAppAdapter() {
		super(NotificationChannel.IN_APP);
	}

}
