package com.homeservice.api.communications.channel;

import com.homeservice.api.communications.NotificationChannel;

/** The fake email adapter: records messages, sends nothing. Local and test profiles only. */
public class FakeEmailAdapter extends FakeChannelAdapter {

	public FakeEmailAdapter() {
		super(NotificationChannel.EMAIL);
	}

}
