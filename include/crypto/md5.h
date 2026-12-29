#ifndef CERO_CRYPTO_MD5_H
#define CERO_CRYPTO_MD5_H

#include <stddef.h>
#include <stdint.h>

#define MD5_DIGEST_LENGTH 16

/* Only for the uuid of the offline accounts: it protects nothing. */
void md5(const uint8_t* data, size_t len, uint8_t out[MD5_DIGEST_LENGTH]);

#endif
