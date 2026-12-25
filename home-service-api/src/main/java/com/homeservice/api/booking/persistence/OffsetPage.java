package com.homeservice.api.booking.persistence;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/**
 * A page at any offset (the queries give their own order): what the contract's opaque cursors
 * encode. {@link org.springframework.data.domain.PageRequest} only starts pages at multiples of
 * their size.
 */
public record OffsetPage(long offset, int size) implements Pageable {

	public OffsetPage {
		if (offset < 0 || size < 1) {
			throw new IllegalArgumentException("A page has an offset of 0 or more and a size of 1 or more");
		}
	}

	@Override
	public int getPageNumber() {
		return (int) (this.offset / this.size);
	}

	@Override
	public int getPageSize() {
		return this.size;
	}

	@Override
	public long getOffset() {
		return this.offset;
	}

	@Override
	public Sort getSort() {
		return Sort.unsorted();
	}

	@Override
	public Pageable next() {
		return new OffsetPage(this.offset + this.size, this.size);
	}

	@Override
	public Pageable previousOrFirst() {
		return new OffsetPage(Math.max(0, this.offset - this.size), this.size);
	}

	@Override
	public Pageable first() {
		return new OffsetPage(0, this.size);
	}

	@Override
	public Pageable withPage(int pageNumber) {
		return new OffsetPage((long) pageNumber * this.size, this.size);
	}

	@Override
	public boolean hasPrevious() {
		return this.offset > 0;
	}

}
