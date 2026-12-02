package com.tbank.trips.service;

import com.tbank.trips.dto.booking.Extras;
import com.tbank.trips.dto.booking.FlightOffer;
import com.tbank.trips.dto.booking.HotelOffer;
import com.tbank.trips.dto.booking.HotelStay;
import com.tbank.trips.saga.Orchestrator;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.IntStream;

@Service
@Orchestrator
public class BookingCatalog {
    private record City(String name, List<String> airports, int offset, double latitude, double longitude) {
        String airport(int variant) {
            return airports.get(variant % airports.size());
        }
    }
    private record FlightTemplate(String airline, String code, LocalTime departure, int fare) {}
    private record HotelTemplate(String name, String location, int distance, double rating,
                                 int reviews, String photoKey, int nightlyRate) {}

    private static final Map<String, City> CITIES = Map.of(
            "OMS", new City("Омск", List.of("OMS"), 6, 54.97, 73.31),
            "MOW", new City("Москва", List.of("SVO", "DME", "VKO"), 3, 55.97, 37.41),
            "LED", new City("Санкт-Петербург", List.of("LED"), 3, 59.80, 30.26),
            "KZN", new City("Казань", List.of("KZN"), 3, 55.61, 49.28),
            "SVX", new City("Екатеринбург", List.of("SVX"), 5, 56.74, 60.80),
            "AER", new City("Сочи", List.of("AER"), 3, 43.45, 39.96)
    );
    private static final List<FlightTemplate> FLIGHTS = List.of(
            new FlightTemplate("Аэрофлот", "SU", LocalTime.of(7, 25), 6750),
            new FlightTemplate("S7 Airlines", "S7", LocalTime.of(11, 10), 7130),
            new FlightTemplate("Уральские авиалинии", "U6", LocalTime.of(15, 40), 6320),
            new FlightTemplate("Победа", "DP", LocalTime.of(22, 15), 5470)
    );
    private static final List<HotelTemplate> HOTELS = List.of(
            new HotelTemplate("Гранд Отель", "Исторический центр", 400, 9.3, 1842, "hotel-1", 5200),
            new HotelTemplate("Бутик-отель Арт", "Центральный район", 850, 9.1, 1087, "hotel-2", 4350),
            new HotelTemplate("Парк Отель", "Рядом с городским парком", 1250, 8.8, 763, "hotel-3", 3650),
            new HotelTemplate("Отель Панорама", "Деловой район", 1600, 8.9, 956, "hotel-4", 4700)
    );
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final Extras EXTRAS = new Extras(690, 2490, "RUB");

    public List<FlightOffer> flights(String origin, String destination, LocalDate date, int guests) {
        String from = cityCode(origin);
        String to = cityCode(destination);
        if (from.equals(to)) throw new IllegalArgumentException("Origin and destination must differ");
        if (date == null) throw new IllegalArgumentException("Flight date is required");
        validateGuests(guests);

        City departureCity = CITIES.get(from);
        City arrivalCity = CITIES.get(to);
        int distance = distanceKm(departureCity, arrivalCity);
        int duration = 35 + (int) Math.round(distance / 12.5 / 5) * 5;
        return IntStream.range(0, FLIGHTS.size()).mapToObj(index -> {
            FlightTemplate template = FLIGHTS.get(index);
            LocalDateTime arrival = date.atTime(template.departure())
                    .plusMinutes(duration).plusHours(arrivalCity.offset() - departureCity.offset());
            int number = 100 + Math.floorMod(31 * from.hashCode() + to.hashCode() + index, 1900);
            long price = (template.fare() + distance + 40L * date.getDayOfWeek().getValue()) * guests;
            return new FlightOffer("f-" + from + "-" + to + "-" + date + "-" + guests + "-" + index,
                    from, to, date, arrival.toLocalDate(), template.departure().format(TIME),
                    arrival.toLocalTime().format(TIME), departureCity.airport(index), arrivalCity.airport(index),
                    template.airline(), template.code() + " " + number, duration, price);
        }).toList();
    }

    public List<HotelOffer> hotels(String destination, LocalDate checkInDate, LocalDate checkOutDate, int guests) {
        String city = cityCode(destination);
        if (checkInDate == null || checkOutDate == null || !checkOutDate.isAfter(checkInDate)) {
            throw new IllegalArgumentException("Hotel check-out must be after check-in");
        }
        validateGuests(guests);

        long nights = ChronoUnit.DAYS.between(checkInDate, checkOutDate);
        long rooms = (guests + 1L) / 2;
        return IntStream.range(0, HOTELS.size()).mapToObj(index -> {
            HotelTemplate template = HOTELS.get(index);
            long price;
            try {
                price = Math.multiplyExact(Math.multiplyExact(nights, rooms), template.nightlyRate());
            } catch (ArithmeticException e) {
                throw new IllegalArgumentException("Hotel stay is too large to price");
            }
            return new HotelOffer("h-" + city + "-" + checkInDate + "-" + checkOutDate + "-" + guests + "-" + index,
                    template.name(), city, CITIES.get(city).name() + ", " + template.location(),
                    template.distance(), template.rating(), template.reviews(), template.photoKey(), price);
        }).toList();
    }

    public Extras extras() {
        return EXTRAS;
    }

    public FlightOffer flight(String id, String origin, String destination, LocalDate date, int guests) {
        return flights(origin, destination, date, guests).stream().filter(offer -> offer.id().equals(id))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Flight offer does not match the trip"));
    }

    public HotelOffer hotel(String id, String destination, HotelStay stay, int guests) {
        if (stay == null) throw new IllegalArgumentException("Hotel stay dates are required");
        return hotels(destination, stay.checkInDate(), stay.checkOutDate(), guests).stream()
                .filter(offer -> offer.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Hotel offer does not match the trip"));
    }

    public String cityCode(String value) {
        if (value == null) throw new IllegalArgumentException("City is required");
        String code = value.strip().toUpperCase(Locale.ROOT);
        if (code.equals("SPB")) code = "LED";
        if (!CITIES.containsKey(code)) throw new IllegalArgumentException("Unsupported city: " + value);
        return code;
    }

    private static void validateGuests(int guests) {
        if (guests <= 0) throw new IllegalArgumentException("Guests must be greater than zero");
    }

    private static int distanceKm(City from, City to) {
        double latitude = Math.toRadians(to.latitude() - from.latitude());
        double longitude = Math.toRadians(to.longitude() - from.longitude());
        double a = Math.pow(Math.sin(latitude / 2), 2)
                + Math.cos(Math.toRadians(from.latitude())) * Math.cos(Math.toRadians(to.latitude()))
                * Math.pow(Math.sin(longitude / 2), 2);
        return (int) Math.round(6371 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a)));
    }
}
