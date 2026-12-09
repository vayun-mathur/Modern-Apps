/*
 * ST VL53L4CD Time-of-Flight I2C Driver + Distance-to-Volume & Sip State Machine
 */
#ifndef MA_BOTTLE_TOF_SENSOR_H_
#define MA_BOTTLE_TOF_SENSOR_H_

#include <stdbool.h>
#include <stdint.h>
#include <zephyr/device.h>
#include <zephyr/drivers/gpio.h>

#ifdef __cplusplus
extern "C" {
#endif

#define VL53L4CD_I2C_ADDR 0x29u
#define VL53L4CD_MODEL_ID 0xEBAAu

/** Calibrated bottle geometry used to map ToF distance (mm) -> water volume (mL). */
struct bottle_geometry {
	uint16_t empty_dist_mm;
	uint16_t full_dist_mm;
	uint16_t capacity_ml;
	uint16_t inner_diam_mm;
};

/** Single VL53L4CD measurement outcome. */
struct tof_sample {
	uint16_t distance_mm;
	uint16_t sigma_mm;
	uint16_t signal_kcps;
	uint8_t range_status;
	bool valid;
};

/** Event classification produced by the sip/refill state machine. */
enum tof_event_type {
	TOF_EVENT_NONE = 0,
	TOF_EVENT_SIP,
	TOF_EVENT_REFILL,
};

struct tof_event {
	enum tof_event_type type;
	uint16_t delta_ml;
	uint16_t volume_ml;
	uint16_t distance_mm;
};

/** Stateful sip/refill tracker filtering tilt, slosh, and optical jitter. */
struct tof_sip_tracker {
	bool has_baseline;
	uint16_t baseline_ml;
	uint16_t last_volume_ml;
	uint16_t last_distance_mm;
	uint16_t min_sip_ml;
	uint16_t min_refill_ml;
};

/** Hardware handle for the VL53L4CD sensor. */
struct tof_sensor_ctx {
	const struct device *i2c_dev;
	struct gpio_dt_spec xshut_gpio;
	struct gpio_dt_spec irq_gpio;
	uint16_t timing_budget_ms;
	bool initialized;
};

/** Initialize GPIOs and verify VL53L4CD model ID (0xEBAA), then enter XSHUT standby. */
int tof_sensor_init(struct tof_sensor_ctx *ctx,
		    const struct device *i2c_dev,
		    const struct gpio_dt_spec *xshut_gpio,
		    const struct gpio_dt_spec *irq_gpio,
		    uint16_t timing_budget_ms);

/**
 * Wake VL53L4CD from XSHUT standby, capture a 3-shot slosh-rejected median distance
 * sample (15 ms budget per shot), and return immediately to <5 uA hardware standby.
 */
int tof_sensor_measure_median(struct tof_sensor_ctx *ctx, struct tof_sample *out);

/** Convert a valid ToF distance (mm) to water volume (mL) using bottle geometry. */
uint16_t tof_distance_to_volume_ml(uint16_t distance_mm, const struct bottle_geometry *geom);

/** Initialize the sip/refill state machine thresholds. */
void tof_sip_tracker_init(struct tof_sip_tracker *tracker,
			  uint16_t min_sip_ml,
			  uint16_t min_refill_ml);

/**
 * Feed a settled upright ToF sample into the sip/refill state machine.
 * Rejects tilted, high-sigma, or invalid samples without disturbing baseline.
 */
struct tof_event tof_sip_tracker_update(struct tof_sip_tracker *tracker,
					const struct tof_sample *sample,
					const struct bottle_geometry *geom,
					bool upright);

#ifdef __cplusplus
}
#endif

#endif /* MA_BOTTLE_TOF_SENSOR_H_ */
