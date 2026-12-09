/*
 * ST VL53L8CX 8x8 Multizone Histogram ToF Driver (AN6271 / STSW-IMG039)
 * + Distance-to-Volume & Sip/Refill State Machine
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

/* VL53L8CX I2C address & hardware identity (DS14161 Rev 7 / UM3109) */
#define VL53L8CX_I2C_ADDR         0x29u /* 7-bit address (0x52 8-bit write) */
#define VL53L8CX_DEVICE_ID        0xF0u
#define VL53L8CX_REVISION_ID      0x0Cu
#define VL53L8CX_GRID_ZONES       64u   /* 8x8 native multizone array */
#define VL53L8CX_CENTER_ZONES     12u   /* AN6271 center-4x4 (excl. 4 corners) */
#define VL53L8CX_MIN_DEADZONE_MM  40u   /* Mandatory >= 40-50 mm headspace dead-zone */

/** Calibrated bottle geometry used to map ToF distance (mm) -> water volume (mL). */
struct bottle_geometry {
	uint16_t empty_dist_mm;
	uint16_t full_dist_mm;
	uint16_t capacity_ml;
	uint16_t inner_diam_mm;
};

/** Raw 8x8 multizone histogram frame returned by VL53L8CX (primary target per zone). */
struct tof_multizone_frame {
	uint16_t distance_mm[VL53L8CX_GRID_ZONES];
	uint32_t signal_kcps_per_spad[VL53L8CX_GRID_ZONES];
	uint16_t sigma_mm[VL53L8CX_GRID_ZONES];
	uint8_t target_status[VL53L8CX_GRID_ZONES];
	uint8_t nb_targets[VL53L8CX_GRID_ZONES];
};

/** Single distilled liquid-surface measurement produced from a VL53L8CX 8x8 frame. */
struct tof_sample {
	uint16_t distance_mm;
	uint16_t sigma_mm;
	uint16_t signal_kcps;
	uint8_t range_status;
	uint8_t selected_zone;
	bool specular_peak;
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

/** Stateful sip/refill tracker filtering tilt, slosh, and +/-10-20 mL liquid jitter. */
struct tof_sip_tracker {
	bool has_baseline;
	uint16_t baseline_ml;
	uint16_t last_volume_ml;
	uint16_t last_distance_mm;
	uint16_t min_sip_ml;
	uint16_t min_refill_ml;
};

/** Hardware handle for the power-gated VL53L8CX sensor (U6 1.8V + U7 3.3V LDOs). */
struct tof_sensor_ctx {
	const struct device *i2c_dev;
	struct gpio_dt_spec pwr_en_gpio;
	struct gpio_dt_spec irq_gpio;
	uint16_t integration_ms;
	uint8_t device_id;
	uint8_t revision_id;
	bool initialized;
};

/**
 * Configure power-gate/IRQ GPIOs, assert TOF_PWR_EN (U6 1.8V + U7 3.3V + U8/U9 PCA9306),
 * verify VL53L8CX device/revision ID (0xF0 / 0x0C), and power off to ~0.2 uA sleep.
 */
int tof_sensor_init(struct tof_sensor_ctx *ctx,
		    const struct device *i2c_dev,
		    const struct gpio_dt_spec *pwr_en_gpio,
		    const struct gpio_dt_spec *irq_gpio,
		    uint16_t integration_ms);

/**
 * ST AN6271 / STSW-IMG039 center-zone specular-peak liquid-level selector.
 * Examines the 12 center zones of an 8x8 VL53L8CX frame (prioritizing the inner 2x2),
 * enforces the >= 40 mm top dead-zone, and returns either the dominant specular-peak
 * zone (still clear water) or the center-zone median (agitated/turbid Lambertian water).
 */
bool tof_select_liquid_zone(const struct tof_multizone_frame *frame, struct tof_sample *out);

/**
 * Power up VL53L8CX, capture a 3-frame slosh-rejected median distance using the AN6271
 * center-4x4 specular-peak algorithm (requires CONFIG_MA_BOTTLE_VL53L8CX_ULD for full
 * 84 kB ST ULD firmware download), and immediately cut TOF_PWR_EN for ~0.2 uA sleep.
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
 * Rejects tilted, inverted, high-sigma, dead-zone (<40 mm), or invalid samples.
 */
struct tof_event tof_sip_tracker_update(struct tof_sip_tracker *tracker,
					const struct tof_sample *sample,
					const struct bottle_geometry *geom,
					bool upright);

#ifdef __cplusplus
}
#endif

#endif /* MA_BOTTLE_TOF_SENSOR_H_ */
