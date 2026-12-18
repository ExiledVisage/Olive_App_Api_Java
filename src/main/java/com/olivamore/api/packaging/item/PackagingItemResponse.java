package com.olivamore.api.packaging.item;

import java.time.LocalDateTime;

record PackagingItemResponse(
	Long id,
	String name,
	PackagingItemType type,
	int currentStock,
	long lotCount,
	long activeLotCount,
	boolean isActive,
	LocalDateTime createdAt,
	LocalDateTime updatedAt) {

	/** @param remaining secili fabrikanin lotlarinda kalan; kalemdeki onbellek butun fabrikalar icin ortak */
	static PackagingItemResponse of(PackagingItem item, int remaining, long lotCount, long activeLotCount) {
		return new PackagingItemResponse(item.getId(), item.getName(), item.getType(), remaining,
			lotCount, activeLotCount, item.isActive(), item.getCreatedAt(), item.getUpdatedAt());
	}

}
