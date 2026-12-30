#include "dns_sd.h"

#include <stdlib.h>
#include <string.h>
#include <strings.h>

/* Lives inside the 16 opaque bytes of TXTRecordRef. */
typedef struct {
    uint8_t *data;
    uint16_t len;
} txt_t;

_Static_assert(sizeof(txt_t) <= sizeof(TXTRecordRef), "txt_t must fit in TXTRecordRef");

struct _DNSServiceRef_t { int unused; };

void TXTRecordCreate(TXTRecordRef *ref, uint16_t buffer_len, void *buffer) {
    (void) buffer_len;
    (void) buffer;
    memset(ref, 0, sizeof(*ref));
}

void TXTRecordDeallocate(TXTRecordRef *ref) {
    free(((txt_t *) ref)->data);
    memset(ref, 0, sizeof(*ref));
}

static void remove_key(txt_t *txt, const char *key, size_t key_len) {
    size_t pos = 0;
    while (pos < txt->len) {
        size_t item = 1 + (size_t) txt->data[pos];
        const char *text = (const char *) txt->data + pos + 1;
        if (item > key_len + 1 && text[key_len] == '=' && !strncasecmp(text, key, key_len)) {
            memmove(txt->data + pos, txt->data + pos + item, txt->len - pos - item);
            txt->len -= item;
            return;
        }
        pos += item;
    }
}

DNSServiceErrorType TXTRecordSetValue(TXTRecordRef *ref, const char *key, uint8_t size, const void *value) {
    txt_t *txt = (txt_t *) ref;
    size_t key_len = strlen(key);
    size_t item = key_len + 1 + size;
    if (item > 255) return -65540; /* kDNSServiceErr_BadParam */
    remove_key(txt, key, key_len);
    uint8_t *data = realloc(txt->data, txt->len + 1 + item);
    if (!data) return -65539; /* kDNSServiceErr_NoMemory */
    txt->data = data;
    data += txt->len;
    *data++ = (uint8_t) item;
    memcpy(data, key, key_len);
    data[key_len] = '=';
    memcpy(data + key_len + 1, value, size);
    txt->len += 1 + item;
    return 0;
}

uint16_t TXTRecordGetLength(const TXTRecordRef *ref) { return ((const txt_t *) ref)->len; }

const void *TXTRecordGetBytesPtr(const TXTRecordRef *ref) { return ((const txt_t *) ref)->data; }

DNSServiceErrorType DNSServiceRegister(DNSServiceRef *ref, DNSServiceFlags flags, uint32_t interface_index,
                                       const char *name, const char *regtype, const char *domain,
                                       const char *host, uint16_t port_be, uint16_t txt_len, const void *txt,
                                       DNSServiceRegisterReply callback, void *context) {
    (void) flags; (void) interface_index; (void) domain; (void) host; (void) callback; (void) context;
    *ref = calloc(1, sizeof(struct _DNSServiceRef_t));
    if (!*ref) return -65539;
    return splitcast_advertise(name, regtype, ntohs(port_be), txt, txt_len);
}

/* Java withdraws the advertisement itself when the server stops. */
void DNSServiceRefDeallocate(DNSServiceRef ref) { free(ref); }
