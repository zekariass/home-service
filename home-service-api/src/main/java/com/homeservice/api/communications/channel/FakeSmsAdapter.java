package com.homeservice.api.communications.channel;

import com.homeservice.api.communications.NotificationChannel;

/** The fake SMS adapter: records messages, sends nothing. Local and test profiles only. */
public class FakeSmsAdapter extends FakeChannelAdapter {

	public FakeSmsAdapter() {
		super(NotificationChannel.SMS);
	}

}
