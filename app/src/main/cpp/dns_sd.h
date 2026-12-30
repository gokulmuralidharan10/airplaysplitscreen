/*
 * Minimal stand-in for Apple's dns_sd.h, covering only what UxPlay's dnssd.c
 * uses. Records are assembled here and handed to Android's NsdManager.
 */
#ifndef SPLITCAST_DNS_SD_H
#define SPLITCAST_DNS_SD_H

#include <stdint.h>
#include <arpa/inet.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct _DNSServiceRef_t *DNSServiceRef;
typedef uint32_t DNSServiceFlags;
typedef int32_t DNSServiceErrorType;
typedef union _TXTRecordRef_t { char PrivateData[16]; char *ForceNaturalAlignment; } TXTRecordRef;

typedef void (*DNSServiceRegisterReply)(DNSServiceRef, DNSServiceFlags, DNSServiceErrorType,
                                        const char *, const char *, const char *, void *);

DNSServiceErrorType DNSServiceRegister(DNSServiceRef *ref, DNSServiceFlags flags, uint32_t interface_index,
                                       const char *name, const char *regtype, const char *domain,
                                       const char *host, uint16_t port_be, uint16_t txt_len, const void *txt,
                                       DNSServiceRegisterReply callback, void *context);
void DNSServiceRefDeallocate(DNSServiceRef ref);

void TXTRecordCreate(TXTRecordRef *txt, uint16_t buffer_len, void *buffer);
void TXTRecordDeallocate(TXTRecordRef *txt);
DNSServiceErrorType TXTRecordSetValue(TXTRecordRef *txt, const char *key, uint8_t value_size, const void *value);
uint16_t TXTRecordGetLength(const TXTRecordRef *txt);
const void *TXTRecordGetBytesPtr(const TXTRecordRef *txt);

/* Implemented in splitcast_jni.cpp: advertises the service from Java. */
int splitcast_advertise(const char *name, const char *regtype, uint16_t port,
                        const void *txt, uint16_t txt_len);

#ifdef __cplusplus
}
#endif
#endif
