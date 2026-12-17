# Monitoring

## Current operations

The system can be monitored in the console.
It shows the state of the current operations as shown below.
It shows the http verbs and status codes of the current operations.
Additionally, it shows the CIFS operations and their return code
in a similar format as the WebDAV operations.

```bash
== Current operations
+ testdir/testfile1                                         GET:   200 --> 0:12,4;459.4 KB;6,8 kB/s˄;0,2 kB/s˅
! testdir-unknown/testdir                                   MKCOL: 404 Parent directory does not exist
+ testdir2/Dir5/file12                                      PUT:   200 --> 1:23,4;5375.0KB;7,8kB/s˄;2,2kB/s˅
. testfile12         ## 83% ############...... 0:34s left   GET:       --> 2:23,4;15375.0KB;127,8kB/s˄;1,2kB/s˅;
e file-on-broken-disk                                       GET:   500 Error: I/O error
```

## State of Data Stores

The state of the underlying data stores is visible as well.

It shows the inner organization:
1. which data stores are present? 
2. in what hierarchy are they organized?
3. which store has which: 
   1. size (GB),
   2. capacity (%),
   3. free space (GB), 
   4. Bandwidth utilization (kB/s, read and write)
   5. Redundancy goal and number/bytes of "unmet redundancy"
4. which prefix is routed into which data store?
5. which background jobs run on which data store?
