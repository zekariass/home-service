import { dateTile, durationParts, formatInstant, minutesBetween } from '../when';

describe('when', () => {
  it('shows an instant at the service location, in both calendars and both clocks', () => {
    expect(formatInstant('en', '2027-01-11T05:00:00Z', 'Africa/Addis_Ababa')).toEqual({
      date: expect.stringContaining('January 11, 2027'),
      time: '8:00 AM (2:00 local time)',
    });
  });

  it('gives the date tile in the calendar the customer sees first', () => {
    expect(dateTile('2027-01-11T05:00:00Z', 'Africa/Addis_Ababa', 'GREGORIAN')).toEqual({ weekday: 'MONDAY', day: 11 });
    expect(dateTile('2027-01-11T05:00:00Z', 'Africa/Addis_Ababa', 'ETHIOPIAN')).toEqual({ weekday: 'MONDAY', day: 3 });
  });

  it('answers null rather than guess', () => {
    expect(formatInstant('en', 'not a date', 'Africa/Addis_Ababa')).toBeNull();
  });

  it('measures a visit in whole minutes', () => {
    expect(minutesBetween('2027-01-11T05:00:00Z', '2027-01-11T09:30:00Z')).toBe(270);
    expect(minutesBetween('2027-01-11T09:00:00Z', '2027-01-11T05:00:00Z')).toBe(0);
    expect(durationParts(270)).toEqual({ hours: 4, minutes: 30 });
  });
});
