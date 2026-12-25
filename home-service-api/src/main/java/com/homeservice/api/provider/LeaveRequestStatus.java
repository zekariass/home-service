package com.homeservice.api.provider;

/** Where a leave request is (provider.yaml LeaveRequestStatus, "Leave request"). */
public enum LeaveRequestStatus {

	REQUESTED, APPROVED, DECLINED, CANCELLED;

	/** REQUESTED and APPROVED leave blocks the days for another request. */
	public boolean isOpen() {
		return this == REQUESTED || this == APPROVED;
	}

}
