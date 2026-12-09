#ifndef MA_HUB_SERVER_H
#define MA_HUB_SERVER_H

#include <stdint.h>

int hub_server_start(void);
void hub_server_broadcast_attr(int64_t node_id, uint16_t ep, uint32_t cluster,
			       uint32_t attr_id, const char *value);
void hub_server_broadcast_snapshot(void);

#endif /* MA_HUB_SERVER_H */
