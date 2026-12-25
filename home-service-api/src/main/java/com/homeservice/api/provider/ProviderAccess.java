package com.homeservice.api.provider;

/**
 * The provider permissions the caller holds in the current market (provider.yaml, "Permissions"),
 * which decide what a response withholds and which actions are allowed. The web layer reads them
 * from the identity module's {@code MarketPermissions}; other modules calling the published
 * services in the backend use {@link #BACKEND}, which withholds nothing and is never sent to a
 * client.
 * <p>
 * A manage permission never implies the matching view permission: an operation that acts on
 * withheld data needs both.
 */
public record ProviderAccess(boolean viewProviders, boolean manageProviders, boolean managePipeline,
		boolean viewIdentityDocuments, boolean viewVettingDetails, boolean manageVetting, boolean viewHomeLocation) {

	/** Backend callers (assignment's eligibility checks): nothing withheld, nothing audited as an access. */
	public static final ProviderAccess BACKEND = new ProviderAccess(true, true, true, true, true, true, true);

	/**
	 * The signed-in provider acting on their own record, which the caller has checked: they handle
	 * their own documents of every kind (vetting kinds still need the Q27 switch) and see their own
	 * checks, but never document numbers or home coordinates (provider.yaml MyProviderDocument, Q11,
	 * Q12). Only {@link ProviderSelfService} uses it.
	 */
	static final ProviderAccess OWNER = new ProviderAccess(true, false, true, false, true, true, false);

	/** May handle a document of this kind (create, upload, submit, withdraw). */
	public boolean mayHandle(ProviderDocumentKind kind) {
		return kind.isVetting() ? (this.manageVetting && this.viewVettingDetails) : this.managePipeline;
	}

	/** May verify, reject or revoke a document of this kind. */
	public boolean mayReview(ProviderDocumentKind kind) {
		return kind.isVetting() ? (this.manageVetting && this.viewVettingDetails)
				: (this.managePipeline && this.viewIdentityDocuments);
	}

	/** May see that a document of this kind exists. */
	public boolean maySee(ProviderDocumentKind kind) {
		return !kind.isVetting() || this.viewVettingDetails;
	}

	/** May record an outcome of this stage. */
	public boolean mayRecord(PipelineStage stage) {
		return stage.isVetting() ? (this.manageVetting && this.viewVettingDetails) : this.managePipeline;
	}

}
