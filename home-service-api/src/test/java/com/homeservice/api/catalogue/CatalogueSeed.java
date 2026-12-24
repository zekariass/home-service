package com.homeservice.api.catalogue;

import java.util.UUID;

/** IDs of the seed data the catalogue tests read (markets and catalogue seed migrations). */
public final class CatalogueSeed {

	public static final UUID ETHIOPIA = UUID.fromString("01a2a257-e900-707e-b680-b0b449442485");

	public static final UUID UGANDA = UUID.fromString("01a2a257-e901-71c7-8714-5553c9e209db");

	public static final UUID KAMPALA = UUID.fromString("01a2a257-e903-72f8-b839-5895b816ef90");

	public static final UUID BOLE_ZONE = UUID.fromString("01a2a7ec-220b-7d81-a9ce-c1ff83b759d3");

	public static final UUID KIRKOS_ZONE = UUID.fromString("01a2a7ec-220c-7a75-bcd7-7d9e226d490a");

	public static final UUID ARADA_ZONE = UUID.fromString("01a2a7ec-220d-77d9-9393-e887e1a9e7ac");

	public static final UUID HOUSE_CLEANING = UUID.fromString("01a2a96c-a780-7004-bed5-d4d36fe5bbea");

	public static final String HOUSE_CLEANING_CODE = "house-cleaning";

	private CatalogueSeed() {
	}

}
