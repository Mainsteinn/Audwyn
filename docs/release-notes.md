Small fixes, and groundwork for in-ear detection on more brands.

- Wired headphones: the widget and Quick Settings tile follow EQ on/off, and the hearing test result and its switch show for them too.
- Holding A/B flattens the 40-band dots along with the curve.
- Huawei and Honor earbuds: the wear sensor is read (as documented by OpenFreebuds) and shown in Settings › Headset details. It doesn't pause music until users confirm it works.
- Headset reports have a "Wear sensor" line; tools/log_diff.py shows which bytes changed around each mark, and a GitHub issue form explains how to make a report.
