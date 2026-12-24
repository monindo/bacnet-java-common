# Work with your first values

In this tutorial you write a small program that makes the schedule of one day, turns it into the generic form that
BACnet uses, and reads it back. Then you store it as JSON, and you see how a wrong value is refused. You need no
network and no device.

You need JDK 21 or later and Maven 3.9 or later.

## 1. Make a project

Make a Maven project and add the dependency `bacnet-client`, as
[its README](https://github.com/monindo/bacnet-java-client#add-the-dependency) shows. It brings `bacnet-common`, the
library of this tutorial.

## 2. Write the program

Save this text as `FirstValues.java`, in the Java source directory of the project:

```java
import com.monindo.protocol.bacnet.BACnetProtocolException;
import com.monindo.protocol.bacnet.BACnetValue;
import com.monindo.protocol.bacnet.json.BACnetJson;
import com.monindo.protocol.bacnet.json.JsonLimits;
import com.monindo.protocol.bacnet.type.DailySchedule;
import com.monindo.protocol.bacnet.type.TimeValue;
import java.util.List;

public final class FirstValues {

    public static void main(String[] args) throws Exception {
        DailySchedule monday = new DailySchedule(List.of(
                new TimeValue(new BACnetValue.Time(7, 0, 0, 0), new BACnetValue.Real(21f)),
                new TimeValue(new BACnetValue.Time(18, 30, 0, 0), new BACnetValue.Real(16f))));

        BACnetValue generic = DailySchedule.TYPE.encode(monday);
        DailySchedule copy = DailySchedule.TYPE.decode(generic);
        System.out.println("same after encode and decode: " + copy.equals(monday));

        for (TimeValue change : copy.daySchedule()) {
            if (change.value() instanceof BACnetValue.Real temperature) {
                System.out.println(change.time().hour() + "h" + change.time().minute() + ": " + temperature.value());
            }
        }

        String json = BACnetJson.write(DailySchedule.TYPE, monday);
        DailySchedule stored = BACnetJson.read(DailySchedule.TYPE, json, JsonLimits.DEFAULT);
        System.out.println("same after JSON: " + stored.equals(monday));

        try {
            DailySchedule.TYPE.decode(new BACnetValue.Real(21f));
        } catch (BACnetProtocolException e) {
            System.out.println("refused: a number is not a schedule");
        }
    }
}
```

## 3. Run it

Run the program. It prints:

```text
same after encode and decode: true
7h0: 21.0
18h30: 16.0
same after JSON: true
refused: a number is not a schedule
```

## 4. Look at what happened

- `BACnetValue` is the generic form of a value. `BACnetValue.Real` and `BACnetValue.Time` are two of its kinds. A
  client gives you this form when it reads a property.
- `DailySchedule` and `TimeValue` are typed values: Java records with named parts. `DailySchedule.TYPE` is the
  datatype. It converts between the two forms.
- `BACnetJson` writes a typed value as text, and reads it back. `JsonLimits` bounds the document that it reads.
- `decode` checks the value. A value of another datatype gives a `BACnetProtocolException`.

## 5. Change the schedule

1. Add a third `TimeValue` to `monday`, at 12:00, with the value 19.
2. Run the program again. It prints a third line with `12h0: 19.0`, and the two comparisons are still `true`.

## Next steps

- [Use typed values](../how-to/use-typed-values.md) of any standard property.
- [Convert values to JSON](../how-to/convert-values-to-json.md) with your own limits.
- Read a real schedule from a device with
  [bacnet-java-client](https://github.com/monindo/bacnet-java-client).
