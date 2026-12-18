/**
 * EDE (Engineering Data Exchange) point lists, as CSV text: {@link com.monindo.protocol.bacnet.ede.Ede} reads and
 * writes them. The reader does not trust its input: {@link com.monindo.protocol.bacnet.ede.EdeLimits} bounds it.
 *
 * <p>The column layout is not checked against the EDE specification of the BACnet Interest Group Europe: a file can
 * fail to work with other tools. The package does not read or write the files of state texts.
 */
package com.monindo.protocol.bacnet.ede;
