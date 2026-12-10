/*
 * Copyright (c) 2026 Vayun Mathur
 * SPDX-License-Identifier: Apache-2.0
 *
 * Persistent NVS storage: load-cell calibration + 64-entry offline ring buffer.
 */

#include "scale_store.h"

#include <errno.h>
#include <string.h>

#include <zephyr/drivers/flash.h>
#include <zephyr/fs/nvs.h>
#include <zephyr/logging/log.h>
#include <zephyr/storage/flash_map.h>
#include <zephyr/sys/util.h>

#include "scale_protocol.h"

LOG_MODULE_REGISTER(scale_store, LOG_LEVEL_INF);

#define NVS_PARTITION        storage_partition
#define NVS_PARTITION_DEVICE FIXED_PARTITION_DEVICE(NVS_PARTITION)
#define NVS_PARTITION_OFFSET FIXED_PARTITION_OFFSET(NVS_PARTITION)
#define NVS_PARTITION_SIZE   FIXED_PARTITION_SIZE(NVS_PARTITION)

#define NVS_KEY_CAL          0x0001U
#define NVS_KEY_RING_META    0x0002U
#define NVS_KEY_SLOT_BASE    0x0100U /* 0x0100 .. 0x013F (64 slots) */

struct cal_blob {
	int32_t zero_counts;
	int32_t counts_per_10g_x1000;
	uint8_t valid;
	uint8_t reserved[3];
};

struct ring_meta {
	uint8_t head;         /* oldest unread slot [0..63] */
	uint8_t count;        /* unread entries [0..64] */
	uint16_t next_rec_id; /* monotonic id for CMD_HISTORY_ACK */
};

static struct nvs_fs fs;
static struct ring_meta meta;
static bool store_ready;

static int persist_meta(void)
{
	ssize_t rc = nvs_write(&fs, NVS_KEY_RING_META, &meta, sizeof(meta));
	return (rc >= 0) ? 0 : (int)rc;
}

int scale_store_init(void)
{
	struct flash_pages_info info;

	fs.flash_device = NVS_PARTITION_DEVICE;
	if (!device_is_ready(fs.flash_device)) {
		LOG_ERR("NVS flash device not ready");
		return -ENODEV;
	}

	fs.offset = NVS_PARTITION_OFFSET;
	int err = flash_get_page_info_by_offs(fs.flash_device, fs.offset, &info);
	if (err != 0) {
		return err;
	}
	fs.sector_size = info.size;
	if (info.size == 0U || (NVS_PARTITION_SIZE / info.size) < 2U) {
		LOG_ERR("storage_partition too small for NVS (%u bytes, page %u)",
			(unsigned int)NVS_PARTITION_SIZE, (unsigned int)info.size);
		return -EINVAL;
	}
	fs.sector_count = MIN(3U, (uint16_t)(NVS_PARTITION_SIZE / info.size));

	err = nvs_mount(&fs);
	if (err != 0) {
		LOG_ERR("NVS mount failed (%d)", err);
		return err;
	}

	ssize_t rc = nvs_read(&fs, NVS_KEY_RING_META, &meta, sizeof(meta));
	if (rc != (ssize_t)sizeof(meta) || meta.head >= MA_SCALE_HISTORY_CAPACITY ||
	    meta.count > MA_SCALE_HISTORY_CAPACITY ||
	    meta.next_rec_id == 0U || meta.next_rec_id == MA_SCALE_HISTORY_ACK_ALL) {
		memset(&meta, 0, sizeof(meta));
		meta.next_rec_id = 1U;
		(void)persist_meta();
	}

	store_ready = true;
	LOG_INF("Store mounted: %u offline weigh-ins queued", meta.count);
	return 0;
}

int scale_store_load_cal(struct afe4300_weight_cal *cal)
{
	if (!store_ready || cal == NULL) {
		return -EINVAL;
	}
	struct cal_blob blob;
	ssize_t rc = nvs_read(&fs, NVS_KEY_CAL, &blob, sizeof(blob));
	if (rc != (ssize_t)sizeof(blob) || blob.valid == 0U || blob.counts_per_10g_x1000 <= 0) {
		memset(cal, 0, sizeof(*cal));
		return -ENOENT;
	}
	cal->zero_counts = blob.zero_counts;
	cal->counts_per_10g_x1000 = blob.counts_per_10g_x1000;
	cal->valid = true;
	return 0;
}

int scale_store_save_cal(const struct afe4300_weight_cal *cal)
{
	if (!store_ready || cal == NULL) {
		return -EINVAL;
	}
	struct cal_blob blob = {
		.zero_counts = cal->zero_counts,
		.counts_per_10g_x1000 = cal->counts_per_10g_x1000,
		.valid = cal->valid ? 1U : 0U,
	};
	ssize_t rc = nvs_write(&fs, NVS_KEY_CAL, &blob, sizeof(blob));
	return (rc >= 0) ? 0 : (int)rc;
}

int scale_store_push_history(uint32_t timestamp_s, uint16_t weight_10g, uint16_t r50_deci_ohm,
			     uint16_t r500_deci_ohm, uint8_t flags)
{
	if (!store_ready) {
		return -ENODEV;
	}

	struct ring_meta prev = meta;
	struct ring_meta next = meta;
	uint8_t tail;
	if (next.count == MA_SCALE_HISTORY_CAPACITY) {
		/* Ring full: overwrite oldest slot and advance head. */
		tail = next.head;
		next.head = (uint8_t)((next.head + 1U) % MA_SCALE_HISTORY_CAPACITY);
	} else {
		tail = (uint8_t)((next.head + next.count) % MA_SCALE_HISTORY_CAPACITY);
		next.count++;
	}

	uint16_t rec_id = next.next_rec_id++;
	if (next.next_rec_id == 0U || next.next_rec_id == MA_SCALE_HISTORY_ACK_ALL) {
		next.next_rec_id = 1U;
	}

	struct scale_history_entry entry = {
		.record_id = rec_id,
		.timestamp_s = timestamp_s,
		.weight_10g = weight_10g,
		.r50_deci_ohm = r50_deci_ohm,
		.r500_deci_ohm = r500_deci_ohm,
		.flags = flags,
		.reserved = 0U,
	};

	ssize_t rc = nvs_write(&fs, (uint16_t)(NVS_KEY_SLOT_BASE + tail), &entry, sizeof(entry));
	if (rc < 0) {
		return (int)rc;
	}
	meta = next;
	int err = persist_meta();
	if (err != 0) {
		meta = prev;
	}
	return err;
}

uint8_t scale_store_history_count(void)
{
	return store_ready ? meta.count : 0U;
}

int scale_store_history_get(uint8_t index, struct scale_history_entry *out)
{
	if (!store_ready || out == NULL || index >= meta.count) {
		return -ENOENT;
	}
	uint8_t slot = (uint8_t)((meta.head + index) % MA_SCALE_HISTORY_CAPACITY);
	ssize_t rc = nvs_read(&fs, (uint16_t)(NVS_KEY_SLOT_BASE + slot), out, sizeof(*out));
	return (rc == (ssize_t)sizeof(*out)) ? 0 : -EIO;
}

int scale_store_history_ack(uint16_t last_record_id)
{
	if (!store_ready) {
		return -ENODEV;
	}
	if (last_record_id == MA_SCALE_HISTORY_ACK_ALL) {
		return scale_store_history_clear();
	}
	if (meta.count == 0U) {
		return 0;
	}

	uint8_t drop = 0U;
	bool found = false;
	for (uint8_t i = 0; i < meta.count; i++) {
		struct scale_history_entry e;
		if (scale_store_history_get(i, &e) != 0) {
			break;
		}
		if (e.record_id == last_record_id) {
			drop = (uint8_t)(i + 1U);
			found = true;
			break;
		}
	}
	if (!found) {
		/* Requested id not present (or unreadable); drop nothing. */
		return 0;
	}

	struct ring_meta prev = meta;
	meta.head = (uint8_t)((meta.head + drop) % MA_SCALE_HISTORY_CAPACITY);
	meta.count = (uint8_t)(meta.count - drop);
	int err = persist_meta();
	if (err != 0) {
		meta = prev;
		return err;
	}
	LOG_INF("Acked %u history entries up to id=%u (%u remaining)", drop, last_record_id,
		meta.count);
	return 0;
}

int scale_store_history_clear(void)
{
	if (!store_ready) {
		return -ENODEV;
	}
	struct ring_meta prev = meta;
	meta.head = 0U;
	meta.count = 0U;
	int err = persist_meta();
	if (err != 0) {
		meta = prev;
	}
	return err;
}
