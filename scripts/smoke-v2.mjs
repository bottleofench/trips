import assert from 'node:assert/strict';
import { randomUUID } from 'node:crypto';
import { readFile, writeFile } from 'node:fs/promises';
import { setTimeout as delay } from 'node:timers/promises';

// Run against an isolated stack. Failure simulators affect the next booking on the target provider.
const apiTarget = process.env.TRIPS_API_TARGET ?? 'http://127.0.0.1:8080';
const providerTarget = process.env.TRIPS_PROVIDER_TARGET ?? 'http://127.0.0.1:8081';
const tripPath = '/api/v2/trips';
const catalogPath = '/api/v2/catalog';
const newKey = () => `smoke-v2-${randomUUID()}`;
const getTrip = id => request(`${tripPath}/${encodeURIComponent(id)}`);
const getByKey = key => request(`${tripPath}/by-key/${encodeURIComponent(key)}`);

async function request(path, { method = 'GET', target = apiTarget, key, body, status = 200 } = {}) {
  const url = new URL(path, target);
  const headers = {};
  if (key) headers['Idempotency-Key'] = key;
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  const response = await fetch(url, {
    method,
    headers,
    body: JSON.stringify(body),
    signal: AbortSignal.timeout(10_000),
  });
  const content = await response.text();
  assert.equal(response.status, status, `${method} ${url} returned ${response.status}\n${content}`);
  return content ? JSON.parse(content) : undefined;
}

function mutate(method, path, body, key = newKey()) {
  return request(path, { method, body, key, status: 202 });
}

function simulateFailure(step) {
  return request(`/api/admin/simulate-fail/${step}`, { method: 'POST', target: providerTarget });
}

function dateIn(days) {
  const date = new Date();
  date.setUTCDate(date.getUTCDate() + days);
  return date.toISOString().slice(0, 10);
}

async function loadCatalog() {
  const origin = 'OMS';
  const destination = 'MOW';
  const departureDate = dateIn(14);
  const returnDate = dateIn(18);
  const guests = 1;
  const hotelStay = { checkInDate: departureDate, checkOutDate: returnDate };
  const search = (type, params) => request(`${catalogPath}/${type}?${new URLSearchParams(params)}`);
  const [outboundFlights, returnFlights, hotels, extras] = await Promise.all([
    search('flights', { origin, destination, date: departureDate, guests }),
    search('flights', { origin: destination, destination: origin, date: returnDate, guests }),
    search('hotels', { destination, ...hotelStay, guests }),
    request(`${catalogPath}/extras`),
  ]);
  assert.ok(outboundFlights[0]?.id, 'The outbound catalog must offer a flight');
  assert.ok(returnFlights[0]?.id && returnFlights[1]?.id, 'The return catalog must offer two flights');
  assert.notEqual(returnFlights[0].id, returnFlights[1].id, 'Return flight choices must be distinct');
  assert.ok(hotels[0]?.id && hotels[1]?.id, 'The hotel catalog must offer two hotels');
  assert.notEqual(hotels[0].id, hotels[1].id, 'Hotel choices must be distinct');
  return {
    origin, destination, departureDate, returnDate, guests, hotelStay, extras,
    outbound: outboundFlights[0], inbound: returnFlights[0], alternateReturn: returnFlights[1],
    hotel: hotels[0], alternateHotel: hotels[1],
  };
}

function tripRequest(catalog, { roundTrip = false, hotel = false, insurance = false, transfer = false } = {}) {
  return {
    tripType: roundTrip ? 'ROUND_TRIP' : 'ONE_WAY',
    origin: catalog.origin,
    destination: catalog.destination,
    departureDate: catalog.departureDate,
    returnDate: roundTrip ? catalog.returnDate : null,
    guests: catalog.guests,
    outboundFlightId: catalog.outbound.id,
    returnFlightId: roundTrip ? catalog.inbound.id : null,
    hotel: hotel ? { hotelId: catalog.hotel.id, ...catalog.hotelStay } : null,
    withInsurance: insurance,
    withTransfer: transfer,
  };
}

async function waitForTrip(id, predicate, description) {
  const deadline = Date.now() + 45_000;
  let snapshot;
  do {
    snapshot = await getTrip(id);
    if (predicate(snapshot)) return snapshot;
    await delay(250);
  } while (Date.now() < deadline);
  assert.fail(`Trip ${id} did not reach ${description}. Last snapshot:\n${JSON.stringify(snapshot, null, 2)}`);
}

const waitForStatus = (id, status) => waitForTrip(id, trip => trip.status === status, status);

function waitForHotelChange(id, changeId, status) {
  assert.ok(changeId, 'Hotel change must have an operation ID');
  return waitForTrip(id, trip => trip.hotelChange?.id === changeId && trip.hotelChange.status === status,
    `hotel change ${changeId} in ${status}`);
}

function getFlight(trip, direction) {
  const flight = trip.flights.find(step => step.direction === direction);
  assert.ok(flight, `Trip ${trip.id} must contain a ${direction} flight`);
  return flight;
}

function assertBooked(step, label, selection) {
  assert.equal(step?.status, 'SUCCESS', `${label} must be confirmed`);
  assert.ok(step.bookingId, `${label} must have a provider booking ID`);
  if (selection) assert.equal(step.id, selection.id, `${label} must match the selected offer`);
}

function assertHeld(actual, previous, label) {
  assertBooked(actual, label);
  assert.equal(actual.bookingId, previous.bookingId, `${label} must keep its provider booking ID`);
}

function assertTotal(trip, currency, ...prices) {
  assert.equal(trip.currency, currency, 'Trip currency');
  assert.ok(prices.every(Number.isSafeInteger), 'Expected whole-ruble prices from the catalog');
  assert.equal(trip.totalPrice, prices.reduce((total, price) => total + price, 0), 'Trip total');
}

async function createConfirmed(body, key) {
  const created = await mutate('POST', tripPath, body, key);
  assert.ok(created.id, 'Accepted create must include a trip ID');
  return waitForStatus(created.id, 'COMPLETED');
}

function changeHotel(tripId, hotelId, key) {
  return mutate('PUT', `${tripPath}/${encodeURIComponent(tripId)}/hotel`, { hotelId }, key);
}

async function prepareRejectedReturn(catalog) {
  const key = newKey();
  await simulateFailure('flight?direction=RETURN');
  const created = await mutate('POST', tripPath, tripRequest(catalog, { roundTrip: true }), key);
  const waiting = await waitForTrip(created.id, trip => trip.status === 'WAITING_FOR_FLIGHT' &&
    getFlight(trip, 'OUTBOUND').status === 'SUCCESS', 'a rejected flight with the outbound confirmed');
  assert.equal(waiting.waitingDirection, 'RETURN');
  assertBooked(getFlight(waiting, 'OUTBOUND'), 'Outbound flight', catalog.outbound);
  const rejected = getFlight(waiting, 'RETURN');
  assert.equal(rejected.id, catalog.inbound.id);
  assert.equal(rejected.status, 'FAILED');
  assert.ok(!rejected.bookingId, 'A rejected return must have no booking ID');
  return { key, trip: waiting };
}

async function bookAlternativeReturn(waiting, alternative) {
  await mutate('PUT', `${tripPath}/${encodeURIComponent(waiting.id)}/flights/RETURN`, { flightId: alternative.id });
  const completed = await waitForStatus(waiting.id, 'COMPLETED');
  assert.equal(completed.waitingDirection, null);
  assertHeld(getFlight(completed, 'OUTBOUND'), getFlight(waiting, 'OUTBOUND'), 'Outbound flight');
  assertBooked(getFlight(completed, 'RETURN'), 'Return flight', alternative);
  return completed;
}

async function run(name, scenario) {
  try {
    await scenario();
  } catch (error) {
    throw new Error(name, { cause: error });
  }
  console.log(`PASS ${name}`);
}

async function smoke() {
  const catalog = await loadCatalog();
  const { outbound, inbound, hotel, alternateHotel, extras } = catalog;
  const confirmedStay = tripRequest(catalog, { hotel: true, insurance: true, transfer: true });

  await run('One-way trip confirms only the outbound flight', async () => {
    const trip = await createConfirmed(tripRequest(catalog));
    assert.equal(trip.tripType, 'ONE_WAY');
    assert.equal(trip.flights.length, 1);
    assertBooked(getFlight(trip, 'OUTBOUND'), 'Outbound flight', outbound);
    assert.equal(trip.hotel, null);
    assert.equal(trip.insurance.status, 'NOT_REQUESTED');
    assert.equal(trip.transfer.status, 'NOT_REQUESTED');
    assertTotal(trip, extras.currency, outbound.price);
  });

  await run('Round trip confirms separate outbound and return bookings', async () => {
    const trip = await createConfirmed(tripRequest(catalog, { roundTrip: true }));
    assert.equal(trip.tripType, 'ROUND_TRIP');
    assert.equal(trip.flights.length, 2);
    const outboundFlight = getFlight(trip, 'OUTBOUND');
    const returnFlight = getFlight(trip, 'RETURN');
    assertBooked(outboundFlight, 'Outbound flight', outbound);
    assertBooked(returnFlight, 'Return flight', inbound);
    assert.notEqual(outboundFlight.bookingId, returnFlight.bookingId);
    assertTotal(trip, extras.currency, outbound.price, inbound.price);
  });

  await run('Reselecting a rejected return keeps the original outbound reservation', async () => {
    const { trip } = await prepareRejectedReturn(catalog);
    const completed = await bookAlternativeReturn(trip, catalog.alternateReturn);
    assert.equal(completed.flights.length, 2);
    assertTotal(completed, extras.currency, outbound.price, catalog.alternateReturn.price);
  });

  await run('Two rejected same-day flights can be replaced without stranding the return', async () => {
    const date = catalog.departureDate;
    const search = (origin, destination) => request(`${catalogPath}/flights?${new URLSearchParams({
      origin, destination, date, guests: catalog.guests,
    })}`);
    const [outboundFlights, returnFlights] = await Promise.all([
      search(catalog.origin, catalog.destination), search(catalog.destination, catalog.origin),
    ]);
    const connects = (out, inbound) => `${out.arrivalDate}T${out.arrivalTime}` < `${inbound.date}T${inbound.departureTime}`;
    const original = outboundFlights[0];
    const inbound = returnFlights.find(flight => connects(original, flight));
    const alternative = outboundFlights.find(flight => flight.id !== original.id && !connects(flight, inbound)
      && returnFlights.some(candidate => connects(flight, candidate)));
    const impossible = outboundFlights.find(flight => !returnFlights.some(candidate => connects(flight, candidate)));
    assert.ok(inbound && alternative && impossible, 'Catalog must include both recoverable and impossible selections');
    await simulateFailure('flight?direction=OUTBOUND');
    await simulateFailure('flight?direction=RETURN');
    const created = await mutate('POST', tripPath, tripRequest({
      ...catalog, returnDate: date, outbound: original, inbound,
    }, { roundTrip: true }));
    const waiting = await waitForStatus(created.id, 'WAITING_FOR_FLIGHT');
    assert.equal(waiting.waitingDirection, 'OUTBOUND');
    assert.equal(getFlight(waiting, 'RETURN').status, 'FAILED');
    const outboundPath = `${tripPath}/${created.id}/flights/OUTBOUND`;
    await request(outboundPath, { method: 'PUT', key: newKey(), body: { flightId: impossible.id }, status: 400 });
    await mutate('PUT', outboundPath, { flightId: alternative.id });
    const waitingForReturn = await waitForTrip(created.id,
      trip => trip.status === 'WAITING_FOR_FLIGHT' && trip.waitingDirection === 'RETURN', 'a replacement return');
    assertBooked(getFlight(waitingForReturn, 'OUTBOUND'), 'Replacement outbound', alternative);
    await bookAlternativeReturn(waitingForReturn, returnFlights.find(flight => connects(alternative, flight)));
  });

  await run('Declining an unavailable hotel keeps the flight and drops the transfer', async () => {
    await simulateFailure('hotel');
    const created = await mutate('POST', tripPath, confirmedStay);
    const waiting = await waitForStatus(created.id, 'WAITING_FOR_HOTEL');
    assertBooked(getFlight(waiting, 'OUTBOUND'), 'Outbound flight', outbound);
    assert.equal(waiting.hotel?.id, hotel.id);
    assert.equal(waiting.hotel.status, 'FAILED');
    await changeHotel(created.id, null);
    const completed = await waitForStatus(created.id, 'COMPLETED');
    assertHeld(getFlight(completed, 'OUTBOUND'), getFlight(waiting, 'OUTBOUND'), 'Outbound flight');
    assertBooked(completed.insurance, 'Insurance');
    assert.equal(completed.hotel, null);
    assert.equal(completed.transfer.status, 'NOT_REQUESTED');
    assertTotal(completed, extras.currency, outbound.price, extras.insurance);
  });

  await run('Replacing a confirmed hotel replaces its transfer and replays safely', async () => {
    const original = await createConfirmed(confirmedStay);
    assertBooked(original.hotel, 'Original hotel', hotel);
    assertBooked(original.transfer, 'Original transfer');
    const key = newKey();
    const accepted = await changeHotel(original.id, alternateHotel.id, key);
    assert.equal(accepted.status, 'COMPLETED');
    assert.equal(accepted.hotelChange?.status, 'IN_PROGRESS');
    assert.equal(accepted.operationId, accepted.hotelChange.id);
    assertHeld(accepted.hotel, original.hotel, 'Original hotel during replacement');
    assertHeld(accepted.transfer, original.transfer, 'Original transfer during replacement');
    const updated = await waitForHotelChange(original.id, accepted.hotelChange.id, 'SUCCEEDED');
    assert.equal(updated.status, 'COMPLETED');
    assertBooked(updated.hotel, 'Replacement hotel', alternateHotel);
    assertBooked(updated.transfer, 'Replacement transfer');
    assert.notEqual(updated.hotel.bookingId, original.hotel.bookingId);
    assert.notEqual(updated.transfer.bookingId, original.transfer.bookingId);
    assert.deepEqual(updated.hotelStay, catalog.hotelStay);
    assertHeld(getFlight(updated, 'OUTBOUND'), getFlight(original, 'OUTBOUND'), 'Outbound flight');
    assertHeld(updated.insurance, original.insurance, 'Insurance');
    assertTotal(updated, extras.currency, outbound.price, alternateHotel.price, extras.insurance, extras.transfer);
    const { operationId, ...replayed } = await changeHotel(original.id, alternateHotel.id, key);
    assert.equal(operationId, accepted.operationId);
    assert.deepEqual(replayed, updated);
  });

  await run('Removing a confirmed hotel cancels its transfer and preserves the flight and insurance', async () => {
    const original = await createConfirmed(confirmedStay);
    assertBooked(original.hotel, 'Original hotel', hotel);
    assertBooked(original.transfer, 'Original transfer');
    const accepted = await changeHotel(original.id, null);
    const updated = await waitForHotelChange(original.id, accepted.hotelChange?.id, 'SUCCEEDED');
    assert.equal(updated.status, 'COMPLETED');
    assert.equal(updated.hotel, null);
    assert.equal(updated.transfer.status, 'CANCELLED');
    assertHeld(getFlight(updated, 'OUTBOUND'), getFlight(original, 'OUTBOUND'), 'Outbound flight');
    assertHeld(updated.insurance, original.insurance, 'Insurance');
    assertTotal(updated, extras.currency, outbound.price, extras.insurance);
  });

  await run('Removing a hotel clears an earlier failure for its transfer', async () => {
    await simulateFailure('transfer');
    const original = await createConfirmed(confirmedStay);
    assert.equal(original.transfer.status, 'FAILED');
    assert.ok(original.failureReason);
    const accepted = await changeHotel(original.id, null);
    const updated = await waitForHotelChange(original.id, accepted.hotelChange?.id, 'SUCCEEDED');
    assert.equal(updated.hotel, null);
    assert.equal(updated.transfer.status, 'NOT_REQUESTED');
    assert.equal(updated.failureReason, null);
    assertHeld(getFlight(updated, 'OUTBOUND'), getFlight(original, 'OUTBOUND'), 'Outbound flight');
    assertHeld(updated.insurance, original.insurance, 'Insurance');
    assertTotal(updated, extras.currency, outbound.price, extras.insurance);
  });

  await run('A failed replacement transfer preserves the original hotel and transfer', async () => {
    const original = await createConfirmed(confirmedStay);
    assertBooked(original.hotel, 'Original hotel', hotel);
    assertBooked(original.transfer, 'Original transfer');
    await simulateFailure('transfer');
    const accepted = await changeHotel(original.id, alternateHotel.id);
    const updated = await waitForHotelChange(original.id, accepted.hotelChange?.id, 'FAILED');
    assert.equal(updated.status, 'COMPLETED');
    assert.ok(updated.hotelChange.failureReason, 'Failed hotel change must explain the failure');
    assertBooked(updated.hotel, 'Original hotel', hotel);
    assertHeld(updated.hotel, original.hotel, 'Original hotel');
    assertHeld(updated.transfer, original.transfer, 'Original transfer');
    assertHeld(getFlight(updated, 'OUTBOUND'), getFlight(original, 'OUTBOUND'), 'Outbound flight');
    assertHeld(updated.insurance, original.insurance, 'Insurance');
    assertTotal(updated, extras.currency, outbound.price, hotel.price, extras.insurance, extras.transfer);
  });

  await run('Concurrent create retries and lookup by key resolve to one stable trip', async () => {
    const key = newKey();
    const body = tripRequest(catalog, { roundTrip: true });
    const [first, repeated] = await Promise.all([
      mutate('POST', tripPath, body, key),
      mutate('POST', tripPath, body, key),
    ]);
    assert.ok(first.id, 'An accepted create must include a trip ID');
    assert.equal(repeated.id, first.id);
    const completed = await waitForStatus(first.id, 'COMPLETED');
    assert.deepEqual(await getByKey(key), completed);
    assert.deepEqual(await mutate('POST', tripPath, body, key), completed);
  });

  await run('Full cancellation releases both flights, hotel, insurance, and transfer', async () => {
    const trip = await createConfirmed(tripRequest(catalog, {
      roundTrip: true, hotel: true, insurance: true, transfer: true,
    }));
    assertBooked(getFlight(trip, 'OUTBOUND'), 'Outbound flight', outbound);
    assertBooked(getFlight(trip, 'RETURN'), 'Return flight', inbound);
    assertBooked(trip.hotel, 'Hotel', hotel);
    assertBooked(trip.insurance, 'Insurance');
    assertBooked(trip.transfer, 'Transfer');
    const key = newKey();
    const cancelPath = `${tripPath}/${encodeURIComponent(trip.id)}/cancel`;
    await mutate('POST', cancelPath, undefined, key);
    const cancelled = await waitForStatus(trip.id, 'CANCELLED');
    assert.equal(getFlight(cancelled, 'OUTBOUND').status, 'CANCELLED');
    assert.equal(getFlight(cancelled, 'RETURN').status, 'CANCELLED');
    assert.equal(cancelled.hotel?.status, 'CANCELLED');
    assert.equal(cancelled.insurance.status, 'CANCELLED');
    assert.equal(cancelled.transfer.status, 'CANCELLED');
    assertTotal(cancelled, extras.currency);
    assert.deepEqual(await mutate('POST', cancelPath, undefined, key), cancelled);
  });
}

async function prepareRestart(manifestPath) {
  const catalog = await loadCatalog();
  const waiting = await prepareRejectedReturn(catalog);
  const key = newKey();
  const body = tripRequest(catalog, {
    roundTrip: true, hotel: true, insurance: true, transfer: true,
  });
  const confirmed = await createConfirmed(body, key);
  assertBooked(confirmed.hotel, 'Confirmed hotel', catalog.hotel);
  assertBooked(confirmed.transfer, 'Confirmed transfer');
  await writeFile(manifestPath, JSON.stringify({
    waiting, confirmed: { key, body, trip: confirmed }, alternateReturn: catalog.alternateReturn,
  }, null, 2));
  console.log(`READY to restart with waiting trip ${waiting.trip.id} and confirmed trip ${confirmed.id}`);
}

async function verifyRestart(manifestPath) {
  const { waiting, confirmed, alternateReturn } = JSON.parse(await readFile(manifestPath, 'utf8'));
  await run('Restart preserves waiting and confirmed orders and their idempotency keys', async () => {
    for (const { key, trip } of [waiting, confirmed]) {
      assert.deepEqual(await getTrip(trip.id), trip);
      assert.deepEqual(await getByKey(key), trip);
    }
    assert.deepEqual(await mutate('POST', tripPath, confirmed.body, confirmed.key), confirmed.trip);
  });
  await run('A waiting trip resumes after restart without rebooking its outbound flight', async () => {
    await bookAlternativeReturn(waiting.trip, alternateReturn);
  });
}

const [mode, manifestPath, ...extraArguments] = process.argv.slice(2);
try {
  if (mode === undefined) await smoke();
  else if (mode === 'prepare-restart' && manifestPath && !extraArguments.length) await prepareRestart(manifestPath);
  else if (mode === 'verify-restart' && manifestPath && !extraArguments.length) await verifyRestart(manifestPath);
  else assert.fail('Usage: node scripts/smoke-v2.mjs [prepare-restart|verify-restart <manifest-path>]');
} catch (error) {
  console.error(error);
  process.exitCode = 1;
}
