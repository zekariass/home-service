package com.homeservice.api.assignment.web;

import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.homeservice.api.assignment.CandidateQuery;
import com.homeservice.api.assignment.CandidateSearch;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

/**
 * The staff candidate search (assignment.yaml searchAdminCandidates). The body is never logged.
 * Sent with {@code Cache-Control: no-store}.
 */
@RestController
class AdminCandidateSearchController {

	private final CandidateSearch search;

	private final AssignmentCallers callers;

	AdminCandidateSearchController(CandidateSearch search, AssignmentCallers callers) {
		this.search = search;
		this.callers = callers;
	}

	@PostMapping("/api/v1/admin/candidate-searches")
	CandidateSearchResponses.SearchResult searchAdminCandidates(
			@Valid @RequestBody CandidateSearchRequests.SearchInput body, HttpServletResponse response) {
		UUID staff = this.callers.staff(AssignmentCallers.SEARCH_CANDIDATES);
		CandidateQuery query = body.toQuery();
		if (query.target() instanceof CandidateQuery.RequestTarget) {
			this.callers.require(AssignmentCallers.VIEW_REQUESTS);
		}
		response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
		return CandidateSearchResponses.SearchResult.from(this.search.search(query,
				new CandidateSearch.Caller(staff, this.callers.has(AssignmentCallers.VIEW_VETTING_DETAILS))));
	}

}
