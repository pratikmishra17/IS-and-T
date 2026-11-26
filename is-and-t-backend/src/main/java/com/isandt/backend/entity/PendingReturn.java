package com.isandt.backend.entity;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Something still to come back after a task was marked done ("Old laptop"), until an admin marks it
 * returned. The task is done; this is what's left to follow up.
 */
@Entity
@Table(name = "task_pending_returns")
public class PendingReturn {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "task_id")
	private Task task;

	@Column(nullable = false, length = 100)
	private String item;

	@Column(nullable = false)
	private Instant createdAt;

	private Instant returnedAt;

	@Column(length = 200)
	private String returnedBy;

	protected PendingReturn() {
	}

	public PendingReturn(Task task, String item, Instant now) {
		this.task = task;
		this.item = item.strip();
		this.createdAt = now;
	}

	public void markReturned(String by, Instant now) {
		this.returnedAt = now;
		this.returnedBy = by;
	}

	public Long getId() {
		return id;
	}

	public Task getTask() {
		return task;
	}

	public String getItem() {
		return item;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public Instant getReturnedAt() {
		return returnedAt;
	}

	public String getReturnedBy() {
		return returnedBy;
	}

}
